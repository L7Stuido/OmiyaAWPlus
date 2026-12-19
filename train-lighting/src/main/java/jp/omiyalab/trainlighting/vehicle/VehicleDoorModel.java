package jp.omiyalab.trainlighting.vehicle;

import jp.omiyalab.omiyadoors.animation.VehicleDoorState;
import moe.plushie.armourers_workshop.api.core.math.ITransform;
import moe.plushie.armourers_workshop.core.math.*;
import moe.plushie.armourers_workshop.core.skin.Skin;
import moe.plushie.armourers_workshop.core.skin.animation.SkinAnimation;
import moe.plushie.armourers_workshop.core.skin.animation.core.SkinAnimationPose;
import moe.plushie.armourers_workshop.core.skin.animation.core.SkinAnimationTransform;
import moe.plushie.armourers_workshop.core.skin.animation.runtime.SkinAnimationCompiler;
import moe.plushie.armourers_workshop.core.skin.door.IntegratedDoorCatalog;
import moe.plushie.armourers_workshop.core.skin.door.IntegratedDoorCatalog.Role;
import moe.plushie.armourers_workshop.core.skin.molang.MolangVirtualMachine;
import moe.plushie.armourers_workshop.core.skin.molang.thirdparty.bind.ExecutionContextImpl;
import moe.plushie.armourers_workshop.core.skin.part.SkinPart;
import moe.plushie.armourers_workshop.core.skin.texture.SkinPaintTypes;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import java.util.*;
import moe.plushie.armourers_workshop.core.skin.door.PlayerSolid;

/** Immutable per-skin geometry, with numeric keyframes sampled by AW's own interpolation functions. */
public final class VehicleDoorModel {
    public record Node(String id, SkinPart part) {}
    public record Hit(String door, double t, AABB bounds, int seatIndex) {
        public Hit(String door, double t, AABB bounds) { this(door,t,bounds,0); }
        public boolean isSeat() { return seatIndex > 0; }
    }
    record Triangle(Vec3 a, Vec3 b, Vec3 c) {}
    record Mesh(String door, Role role, List<Node> chain, List<Triangle> faces, AABB bounds, List<AABB> collision) {}
    public record Spec(IntegratedDoorCatalog.Door door, Map<String, Role> roles, boolean pinch, int ticks) {}
    public final Map<String, Spec> doors = new LinkedHashMap<>();
    public final List<VehicleDoorState.Group> groups = new ArrayList<>();
    public final Map<String, String> groupNames = new LinkedHashMap<>();
    private final List<Mesh> targets = new ArrayList<>();
    private final List<PlayerSolid> seatShapes = new ArrayList<>();
    private final Set<BlockPos> seatCells = new HashSet<>();
    boolean seatCell(BlockPos cell) { return seatCells.contains(cell); }
    private final Map<OpenVector3f,List<SeatCube>> seatCache = new java.util.concurrent.ConcurrentHashMap<>();
    private final boolean hasSeats;

    public boolean hasSeats() { return hasSeats; }
    public int seatCount() { return seats(OpenVector3f.ZERO).size(); }

    /** CabinPlan uses sixteenths from the top centre, seat cubes use the block centre. */
    public int driverSeat(double x, double y, double z) {
        var target = new net.minecraft.world.phys.Vec3(x / 16, .5 + y / 16, z / 16);
        var cushions = seats(OpenVector3f.ZERO);
        int match = 0;
        for (int i = 0; i < cushions.size(); i++) {
            if (cushions.get(i).top().distanceToSqr(target) > .25 * .25) continue;
            if (match != 0) throw new IllegalArgumentException("驾驶位附近有多个座面");
            match = i + 1;
        }
        if (match == 0) throw new IllegalArgumentException("驾驶位与模型座面相距超过 4 BB，请检查乘务坐标");
        return match;
    }

    List<SeatCube> seats(OpenVector3f rotation) {
        if (!hasSeats) return List.of();
        return seatCache.computeIfAbsent(rotation, angle -> {
            var pose = new OpenPoseStack();
            pose.rotate(new OpenQuaternionf(angle.x(),angle.y(),angle.z(),true));
            return seatShapes.stream().map(shape -> SeatCube.from(shape.transform(pose.last().pose())))
                    .filter(Objects::nonNull).toList();
        });
    }
    record SolidPart(String door,List<Node> chain,List<PlayerSolid> shapes) {}
    record SolidSample(double progress,boolean closing,List<SolidCollision> shapes) {}
    private final List<SolidPart> marked=new ArrayList<>();
    private final Map<BlockPos,Set<SolidPart>> markedCells=new HashMap<>();
    private final Set<BlockPos> placementCells=new HashSet<>();
    private final List<Mesh> shell = new ArrayList<>();
    private record Surface(Mesh mesh, AABB box, OpenPoseStack inverse) {}
    private final Map<OpenVector3f,List<Surface>> shellByRotation = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<OpenVector3f,Map<Mesh,Surface>> closedTargets = new java.util.concurrent.ConcurrentHashMap<>();

    private Surface surface(Mesh mesh, double progress, boolean closing, OpenVector3f rotation) {
        var pose = transform(mesh,progress,closing,rotation);
        var box = transformedBox(mesh.bounds,pose);
        pose.last().pose().invert();
        return new Surface(mesh,box,pose);
    }
    private final Map<String, Map<String, List<SkinAnimation.Animator<?>>>> clips = new HashMap<>();
    private final Map<String, Double> seconds = new HashMap<>();
    private final ExecutionContextImpl context = new ExecutionContextImpl(null);
    private final Map<String, AABB> leafRest = new LinkedHashMap<>();
    private final CompoundTag portLayout = new CompoundTag();
    private final Map<BlockPos,Set<String>> cells = new HashMap<>();
    private final Map<BlockPos,List<AABB>> staticBoxes = new HashMap<>();

    public VehicleDoorModel(Skin skin, List<IntegratedDoorCatalog.Door> catalog, CompoundTag config) {
        var owner = new HashMap<String, String>();
        var nodeRoles = new HashMap<String, Role>();
        var settings = config.getCompound("doors");
        for (var door : catalog) {
            var entry = settings.getCompound(door.id());
            var overrides = entry.getCompound("roles");
            var roles = new HashMap<String, Role>();
            for (var node : door.nodes()) {
                var role = node.role();
                if (overrides.contains(node.id())) {
                    try { role = Role.valueOf(overrides.getString(node.id())); }
                    catch (IllegalArgumentException ignored) {}
                }
                roles.put(node.id(), role);
            }
            if (roles.containsValue(Role.CANDIDATE) || !roles.containsValue(Role.LEAF)) continue;
            // Until explicitly resolved, shared tracks and ambiguous clips must not receive competing clocks.
            if (door.needsReview() && overrides.isEmpty()) continue;
            if (roles.keySet().stream().anyMatch(owner::containsKey)) continue;
            var spec = new Spec(door, Map.copyOf(roles), entry.getBoolean("pinch"),
                    entry.contains("durationTicks") ? Math.clamp(entry.getInt("durationTicks"), 1, 1200) : door.durationTicks());
            doors.put(door.id(), spec);
            roles.forEach((node, role) -> {owner.put(node, door.id()); nodeRoles.put(node, role);});
        }
        hasSeats = PlayerSolid.present(skin.parts(),PlayerSolid.SEAT_KEY);
        if (doors.isEmpty() && !hasSeats && !PlayerSolid.present(skin.parts())) return;
        var groupSettings = config.getCompound("groups");
        for (String id : groupSettings.getAllKeys()) {
            var group = groupSettings.getCompound(id);
            var label = group.getString("name").strip();
            groupNames.put(id, label.isEmpty() ? id : label);
            var members = group.getList("doors", Tag.TAG_STRING).stream().map(Tag::getAsString).toList();
            groups.add(new VehicleDoorState.Group(id, members, !group.contains("manual") || group.getBoolean("manual"), group.getBoolean("inverted")));
        }
        for (var spec : doors.values()) {
            String door = spec.door.id();
            if (groups.stream().anyMatch(group -> group.doors().contains(door))) continue;
            String channel = "door-" + door;
            while (groupNames.containsKey(channel)) channel = "_" + channel;
            groups.add(new VehicleDoorState.Group(channel, List.of(door), true, false));
            groupNames.put(channel, spec.door.name());
        }
        var compiler = new SkinAnimationCompiler(new MolangVirtualMachine());
        var names = new HashSet<String>();
        for (var spec : doors.values()) {
            names.add(spec.door.openClip()); names.add(spec.door.closeClip());
        }
        for (var data : skin.animations()) {
            if (!names.contains(data.name())) continue;
            var compiled = compiler.compile(data);
            var byBone = new HashMap<String, List<SkinAnimation.Animator<?>>>();
            for (var track : compiled.animators()) if (track.channel().isBone())
                byBone.computeIfAbsent(track.bone(), ignored -> new ArrayList<>()).add(track);
            clips.put(data.name(), byBone);
            seconds.put(data.name(), compiled.duration());
        }
        collect(skin.parts(), List.of(), null, null, owner, nodeRoles);
        for (Mesh mesh : targets) if (mesh.role == Role.LEAF)
            leafRest.merge(mesh.door, bounds(mesh, 0, false, OpenVector3f.ZERO), AABB::minmax);
        for (var entry : leafRest.entrySet()) {
            var membership = new net.minecraft.nbt.ListTag();
            for (var group : groups) if (group.doors().contains(entry.getKey()))
                membership.add(net.minecraft.nbt.StringTag.valueOf(group.id()));
            if (membership.isEmpty()) continue;
            var center = entry.getValue().getCenter();
            var marker = new CompoundTag();
            marker.putDouble("X", center.x);
            marker.putDouble("Y", center.y);
            marker.putDouble("Z", center.z);
            marker.put("Groups", membership);
            portLayout.put(entry.getKey(), marker);
        }
        indexCells();
        placementCells.addAll(cells.keySet());
        indexMarkedCells();
        for (var seat : seats(OpenVector3f.ZERO)) {
            var bounds = seat.bounds().move(.5,.5,.5).deflate(1e-6);
            if (bounds.getXsize()>64 || bounds.getYsize()>64 || bounds.getZsize()>64)
                throw new IllegalArgumentException("Oversized seat");
            for (var pos : BlockPos.betweenClosed(BlockPos.containing(bounds.minX,bounds.minY,bounds.minZ),
                    BlockPos.containing(bounds.maxX,bounds.maxY,bounds.maxZ))) {
                seatCells.add(pos.immutable());
                placementCells.add(pos.immutable());
                if (placementCells.size()>8192) throw new IllegalArgumentException("Too many seat cells");
            }
        }
    }

    private void collect(List<SkinPart> parts, List<Node> parents, String owner, Role role,
                         Map<String,String> owners, Map<String,Role> roles) {
        for (var part : parts) {
            var id = (String)part.properties().get("omiya:blockbench_node");
            String door = owners.getOrDefault(id, owner);
            Role partRole = roles.getOrDefault(id, role);
            var chain = new ArrayList<>(parents);
            chain.add(new Node(id, part));
            var solids=PlayerSolid.read(part);
            if (!solids.isEmpty()) marked.add(new SolidPart(door,List.copyOf(chain),solids));
            var cushions = PlayerSolid.read(part,PlayerSolid.SEAT_KEY);
            if (!cushions.isEmpty()) {
                var matrix = partPose(chain,null,0,false,OpenVector3f.ZERO).last().pose();
                for (var cushion : cushions) if (cushion.d()!=null) seatShapes.add(cushion.transform(matrix));
            }
            if (doors.isEmpty() && !hasSeats) {
                collect(part.children(),chain,door,partRole,owners,roles);
                continue;
            }
            var faces = new ArrayList<Triangle>();
            var collision = new LinkedHashSet<AABB>();
            AABB bounds = null;
            for (var geom : part.geometries()) {
                AABB geometryBounds = null;
                for (var face : geom.faces()) {
                if (!face.isVisible()) continue;
                var pose = new OpenPoseStack();
                face.transform().apply(pose);
                Vec3 first = null, previous = null;
                for (var vertex : face.vertices()) {
                    if (vertex.color().paintType() == SkinPaintTypes.NONE) continue;
                    var p = vertex.position().transforming(pose.last().pose());
                    var next = new Vec3(p.x(), p.y(), p.z());
                    if (!Double.isFinite(next.lengthSqr())) continue;
                    if (bounds == null) bounds = new AABB(next, next);
                    else bounds = bounds.minmax(new AABB(next, next));
                    if (partRole == Role.LEAF)
                        geometryBounds = geometryBounds == null ? new AABB(next,next) : geometryBounds.minmax(new AABB(next,next));
                    if (previous != null) faces.add(new Triangle(first, previous, next));
                    if (first != null) previous = next;
                    else first = next;
                }
                }
                if (geometryBounds != null) addCollisionStrips(geometryBounds,collision);
            }
            if (bounds != null && !faces.isEmpty()) {
                var mesh = new Mesh(door, partRole, List.copyOf(chain), List.copyOf(faces), bounds,List.copyOf(collision));
                if (door == null) shell.add(mesh); else targets.add(mesh);
            }
            collect(part.children(), chain, door, partRole, owners, roles);
        }
    }

    /** Keep a rotated thin leaf from occupying the empty corners of its overall axis-aligned envelope. */
    private static void addCollisionStrips(AABB box, Set<AABB> out) {
        boolean alongX = box.getXsize() >= box.getZsize();
        double size = alongX ? box.getXsize() : box.getZsize();
        int count = Math.clamp((int)Math.ceil(size/4.0),1,32); // four AW pixels per strip
        for (int i=0; i<count; i++) {
            double lo=size*i/count, hi=size*(i+1)/count;
            out.add(alongX ? new AABB(box.minX+lo,box.minY,box.minZ,box.minX+hi,box.maxY,box.maxZ)
                    : new AABB(box.minX,box.minY,box.minZ+lo,box.maxX,box.maxY,box.minZ+hi));
        }
    }

    public List<SkinAnimation> automaticClips(List<SkinAnimation> animations) {
        if (clips.isEmpty()) return animations;
        return animations.stream().filter(a -> !clips.containsKey(a.name())).toList();
    }

    public VehicleDoorState newState() {
        return new VehicleDoorState(doors.values().stream().map(d ->
                new VehicleDoorState.Door(d.door.id(), d.ticks, d.pinch)).toList(), groups);
    }

    public static Vec3 rotate(Vec3 point, OpenVector3f angle) {
        var v = new OpenVector3f((float)point.x, (float)point.y, (float)point.z);
        v.transform(new OpenQuaternionf(angle.x(), angle.y(), angle.z(), true));
        return new Vec3(v.x(),v.y(),v.z());
    }

    public Map<String, BlockPos> ports(OpenVector3f rotation) {
        var result = new LinkedHashMap<String, BlockPos>();
        leafRest.forEach((door, box) -> result.put(door, BlockPos.containing(rotate(box.getCenter(), rotation).add(.5,.5,.5))));
        return result;
    }

    public CompoundTag portLayout() { return portLayout.copy(); }

    /** Used by blueprint cable validation while the placed skin is still loading. */
    public static List<String> savedGroupsAt(CompoundTag layout, OpenVector3f rotation, BlockPos offset) {
        var groups = new LinkedHashSet<String>();
        for (String door : layout.getAllKeys()) {
            var marker = layout.getCompound(door);
            var center = new Vec3(marker.getDouble("X"), marker.getDouble("Y"), marker.getDouble("Z"));
            if (BlockPos.containing(rotate(center, rotation).add(.5, .5, .5)).equals(offset))
                marker.getList("Groups", Tag.TAG_STRING).forEach(tag -> groups.add(tag.getAsString()));
        }
        return List.copyOf(groups);
    }

    public record Port(String door, AABB box, List<String> groups) {}

    Map<BlockPos, List<Port>> portBoxes(OpenVector3f rotation) {
        var result = new HashMap<BlockPos, List<Port>>();
        leafRest.forEach((door, box) -> {
            var controls = groups.stream().filter(g -> g.doors().contains(door)).map(VehicleDoorState.Group::id).toList();
            if (controls.isEmpty()) return;
            Vec3 center = rotate(box.getCenter(), rotation).add(.5, .5, .5);
            var cell = BlockPos.containing(center);
            result.computeIfAbsent(cell, ignored -> new ArrayList<>())
                    .add(new Port(door, AABB.ofSize(center, .25, .25, .25).intersect(new AABB(cell)), controls));
        });
        return result;
    }

    public Set<BlockPos> cells() { return cells.keySet(); }
    public boolean hasMarkedSolids() { return !marked.isEmpty(); }
    public Set<BlockPos> placementCells() { return Collections.unmodifiableSet(placementCells); }

    private void indexMarkedCells() {
        for (var part:marked) {
            var spec=doors.get(part.door);
            int steps=spec==null ? 0 : Math.clamp(spec.ticks,16,120);
            for (boolean close:List.of(false,true)) {
                if(close && (spec==null || spec.door.closeClip().isEmpty())) continue;
                var previous=new AABB[part.shapes.size()];
                for(int i=0;i<=steps;i++) {
                    var pose=partPose(part.chain,spec,steps==0 ? 0 : (double)i/steps,close,OpenVector3f.ZERO).last().pose();
                    for(int j=0;j<previous.length;j++) {
                        var next=part.shapes.get(j).transform(pose).bounds().move(.5,.5,.5);
                        var span=previous[j]==null ? next : next.minmax(previous[j]);
                        if(span.getXsize()>256 || span.getYsize()>256 || span.getZsize()>256 ||
                                (span.getXsize()+1)*(span.getYsize()+1)*(span.getZsize()+1)>32768)
                            throw new IllegalArgumentException("Player collision exceeds placement bounds");
                        var lo=BlockPos.containing(span.minX+1e-6,span.minY+1e-6,span.minZ+1e-6);
                        var hi=BlockPos.containing(Math.max(span.minX+1e-6,span.maxX-1e-6),
                                Math.max(span.minY+1e-6,span.maxY-1e-6),Math.max(span.minZ+1e-6,span.maxZ-1e-6));
                        for(var p:BlockPos.betweenClosed(lo,hi)) {
                            var cell=p.immutable();
                            markedCells.computeIfAbsent(cell,k->Collections.newSetFromMap(new IdentityHashMap<>())).add(part);
                            placementCells.add(cell);
                            if(placementCells.size()>8192) throw new IllegalArgumentException("Too many player collision cells");
                        }
                        previous[j]=next;
                    }
                }
            }
        }
    }

    void fillMarked(BlockPos cell,OpenVector3f rotation,VehicleDoorState state,long now,Vec3 offset,
                    boolean moving, Map<SolidPart,SolidSample> samples,net.minecraft.world.phys.shapes.BitSetDiscreteVoxelShape mask) {
        var parts=markedCells.get(cell);
        if (parts==null) return;
        for(var part:parts) {
            if((part.door!=null)!=moving) continue;
            double progress=moving ? state.progress(part.door,now) : 0;
            boolean closing=moving && state.closing(part.door);
            var sample=samples.get(part);
            if(sample==null || sample.progress!=progress || sample.closing!=closing) {
                var pose=partPose(part.chain,doors.get(part.door),progress,closing,rotation).last().pose();
                sample=new SolidSample(progress,closing,part.shapes.stream()
                        .map(s->new SolidCollision(s.transform(pose))).toList());
                samples.put(part,sample);
            }
            for(var shape:sample.shapes) shape.fill(mask,offset);
        }
    }

    Set<String> doorsAtCell(BlockPos cell) { return cells.getOrDefault(cell, Set.of()); }

    private void indexCells() {
        for (var mesh : targets) {
            if (mesh.role != Role.LEAF && mesh.role != Role.BUTTON) continue;
            for (boolean close : List.of(false,true)) {
                if (close && doors.get(mesh.door).door.closeClip().isEmpty()) continue;
                int steps = Math.clamp(doors.get(mesh.door).ticks, 16, 120);
                AABB previous = null;
                for(int i=0; i<=steps; ++i) {
                    var next=bounds(mesh,(double)i/steps,close,OpenVector3f.ZERO).move(.5,.5,.5);
                    var span=previous==null ? next : previous.minmax(next);
                    // Oversized/invalid imports must not reserve unbounded world regions.
                    if (span.getXsize()>64 || span.getYsize()>64 || span.getZsize()>64 ||
                            span.getXsize()*span.getYsize()*span.getZsize()>8192)
                        throw new IllegalArgumentException("Door extends beyond supported placement volume");
                    BlockPos.betweenClosedStream(span).forEach(p -> {
                        cells.computeIfAbsent(p.immutable(),unused -> new LinkedHashSet<>()).add(mesh.door);
                        if(cells.size()>8192) throw new IllegalArgumentException("Too many door cells");
                    });
                    previous=next;
                }
            }
        }
        for (var mesh : shell) {
            if (cells.isEmpty()) break;
            var pose=transform(mesh,0,false,OpenVector3f.ZERO);
            for(var tri : mesh.faces) {
                var a=point(pose,tri.a); var b=point(pose,tri.b); var c=point(pose,tri.c);
                var box=new AABB(a,b).minmax(new AABB(c,c)).inflate(.001).move(.5,.5,.5);
                for(var p:cells.keySet()) if(box.intersects(new AABB(p))) {
                    staticBoxes.computeIfAbsent(p,unused -> new ArrayList<>()).add(box.move(-.5,-.5,-.5));
                }
            }
        }
    }

    List<AABB> shellBoxes(BlockPos cell, OpenVector3f rotation) {
        var pose = new OpenPoseStack();
        pose.rotate(new OpenQuaternionf(rotation.x(),rotation.y(),rotation.z(),true));
        return staticBoxes.getOrDefault(cell,List.of()).stream().map(box -> transformedBox(box,pose)).toList();
    }

    public List<AABB> boxes(BlockPos modelCell, OpenVector3f rotation, VehicleDoorState state, double now, boolean outline) {
        return boxes(modelCell, rotation, state, now, outline, new IdentityHashMap<>());
    }

    record GeometrySample(double progress, boolean closing, List<AABB> boxes) {}
    List<AABB> boxes(BlockPos modelCell, OpenVector3f rotation, VehicleDoorState state, double now, boolean outline,
                     Map<Mesh, GeometrySample> samples) {
        var owners=cells.get(modelCell);
        if(owners==null) return null;
        var result=new ArrayList<AABB>();

        for(var mesh : targets) {
            if (!owners.contains(mesh.door) || (mesh.role!=Role.LEAF && !(outline && mesh.role==Role.BUTTON))) continue;
            double progress = state.progress(mesh.door,now);
            boolean closing = state.closing(mesh.door);
            var sample = samples.get(mesh);
            if (sample == null || progress != sample.progress || closing != sample.closing) {
                var pose = transform(mesh,progress,closing,rotation);
                var pieces = mesh.role == Role.LEAF ? mesh.collision.stream().map(box -> transformedBox(box,pose)).toList()
                        : List.of(transformedBox(mesh.bounds,pose));
                sample = new GeometrySample(progress,closing,pieces);
                samples.put(mesh,sample);
            }
            result.addAll(sample.boxes);
        }
        return result;
    }

    public synchronized SkinAnimationPose pose(String clip, String bone, OpenTransform3f base, double progress) {
        var channels = clips.getOrDefault(clip, Map.of()).get(bone);
        if (channels == null) return null;
        var result = new SkinAnimationPose();
        var t = base.translate(); var r = base.rotation(); var s = base.scale();
        result.setTranslation(t); result.setRotation(r); result.setScale(s);
        int time = SkinAnimation.toTime(progress * seconds.get(clip));
        for (var channel : channels) {
            if (!(channel.frameAtTime(time).evaluate(time, context) instanceof OpenVector3f v)) continue;
            switch (channel.channel()) {
                case TRANSLATION -> result.setTranslation(t.x()+v.x(),t.y()+v.y(),t.z()+v.z());
                case ROTATION -> result.setRotation(r.x()+v.x(),r.y()+v.y(),r.z()+v.z());
                case SCALE -> result.setScale(s.x()*v.x(),s.y()*v.y(),s.z()*v.z());
                default -> {}
            }
        }
        return result;
    }

    String clip(Spec spec, boolean closing) {
        return closing && !spec.door.closeClip().isEmpty() ? spec.door.closeClip() : spec.door.openClip();
    }

    double clipPosition(Spec spec, boolean closing, double progress) {
        return closing && !spec.door.closeClip().isEmpty() ? 1 - progress : progress;
    }

    List<Mesh> opticalParts() { return targets; }
    List<Mesh> shellParts() { return shell; }

    OpenPoseStack transform(Mesh mesh, double progress, boolean closing, OpenVector3f rotation) {
        return partPose(mesh.chain,doors.get(mesh.door),progress,closing,rotation);
    }

    static OpenPoseStack restPose(List<Node> chain) {
        var pose = new OpenPoseStack();
        pose.scale(-1f/16,-1f/16,1f/16);
        for (var node : chain) node.part.transform().apply(pose);
        return pose;
    }

    OpenPoseStack partPose(List<Node> chain,Spec spec,double progress,boolean closing,OpenVector3f rotation) {
        if (spec == null && rotation.equals(OpenVector3f.ZERO)) return restPose(chain);
        var pose = new OpenPoseStack();
        pose.rotate(new OpenQuaternionf(rotation.x(),rotation.y(),rotation.z(),true));
        pose.scale(-1f/16,-1f/16,1f/16);
        for (var node : chain) {
            ITransform transform = node.part.transform();
            if (spec != null && transform instanceof OpenTransform3f base) {
                var state = pose(clip(spec, closing), node.part.name(), base, clipPosition(spec, closing, progress));
                if (state != null) {
                    var animated = new SkinAnimationTransform(base);
                    animated.set(state);
                    transform = animated;
                }
            }
            transform.apply(pose);
        }
        return pose;
    }

    private static Vec3 point(OpenPoseStack stack, Vec3 p) {
        var v = new OpenVector3f((float)p.x,(float)p.y,(float)p.z).transforming(stack.last().pose());
        return new Vec3(v.x(),v.y(),v.z());
    }

    private static AABB transformedBox(AABB box, OpenPoseStack pose) {
        var m = pose.last().pose();
        var c = box.getCenter();
        double x = m.m00*c.x + m.m10*c.y + m.m20*c.z + m.m30;
        double y = m.m01*c.x + m.m11*c.y + m.m21*c.z + m.m31;
        double z = m.m02*c.x + m.m12*c.y + m.m22*c.z + m.m32;
        double a = box.getXsize()*.5, b = box.getYsize()*.5, d = box.getZsize()*.5;
        double dx = Math.abs(m.m00)*a + Math.abs(m.m10)*b + Math.abs(m.m20)*d + .001;
        double dy = Math.abs(m.m01)*a + Math.abs(m.m11)*b + Math.abs(m.m21)*d + .001;
        double dz = Math.abs(m.m02)*a + Math.abs(m.m12)*b + Math.abs(m.m22)*d + .001;
        return new AABB(x-dx,y-dy,z-dz,x+dx,y+dy,z+dz);
    }

    private AABB bounds(Mesh mesh, double progress, boolean closing, OpenVector3f rotation) {
        return transformedBox(mesh.bounds, transform(mesh,progress,closing,rotation));
    }

    public List<AABB> leafBounds(String door, double progress, boolean closing, OpenVector3f rotation) {
        var result = new ArrayList<AABB>();
        for (var mesh : targets) if (mesh.role == Role.LEAF && mesh.door.equals(door))
            result.add(bounds(mesh,progress,closing,rotation));
        return result;
    }

    public List<AABB> leafCollision(String door,double progress,boolean closing,OpenVector3f rotation) {
        var result = new ArrayList<AABB>();
        for (var mesh:targets) if(mesh.role==Role.LEAF && mesh.door.equals(door)) {
            var transform=transform(mesh,progress,closing,rotation);
            for (var box:mesh.collision) result.add(transformedBox(box,transform));
        }
        return result;
    }

    public Hit pick(VehicleDoorState state, double now, OpenVector3f rotation, Vec3 from, Vec3 to) {
        Hit winner = null;
        for (var mesh : targets) {
            if (mesh.role != Role.LEAF && mesh.role != Role.BUTTON) continue;
            double progress = state.progress(mesh.door,now);
            boolean closing = state.closing(mesh.door);
            var item = progress == 0 && !closing ? closedTargets.computeIfAbsent(rotation, angle -> {
                var surfaces = new IdentityHashMap<Mesh,Surface>();
                for (var part : targets) if (part.role==Role.LEAF || part.role==Role.BUTTON)
                    surfaces.put(part,surface(part,0,false,angle));
                return surfaces;
            }).get(mesh) : surface(mesh,progress,closing,rotation);
            var box = item.box;
            if (!box.contains(from) && box.clip(from,to).isEmpty()) continue;
            double t = intersect(mesh,item.inverse,from,to);
            if (Double.isFinite(t) && (winner == null || t < winner.t)) winner = new Hit(mesh.door,t,box);
        }
        var cushions = seats(rotation);
        for (int i=0;i<cushions.size();i++) {
            var seat = cushions.get(i);
            double t = seat.intersect(from,to);
            if (Double.isFinite(t) && (winner == null || t < winner.t))
                winner = new Hit("",t,seat.bounds(),i+1);
        }
        return winner != null && shellVisible(rotation, from, to, winner.t) ? winner : null;
    }

    boolean shellVisible(OpenVector3f rotation, Vec3 from, Vec3 to, double target) {
        var surfaces = shellByRotation.computeIfAbsent(rotation, angle -> shell.stream()
                .map(mesh -> surface(mesh,0,false,angle)).toList());
        for (var item : surfaces) {
            var box = item.box;
            if ((box.contains(from) || box.clip(from,to).isPresent()) && intersect(item.mesh,item.inverse,from,to) + 1e-5 < target) return false;
        }
        return true;
    }

    /** Markers use block coordinates. Meshes use coordinates relative to the AW parent center. */
    public Port pickPort(List<Port> candidates, Vec3 from, Vec3 to, OpenVector3f rotation, Vec3 center) {
        Port nearest = null;
        double distance = Double.POSITIVE_INFINITY;
        for (var port : candidates) {
            var hit = port.box.contains(from) ? from : port.box.clip(from, to).orElse(null);
            if (hit == null) continue;
            double d = hit.distanceToSqr(from);
            if (d < distance) {
                nearest = port;
                distance = d;
            }
        }
        if (nearest == null || distance == 0) return nearest;
        double t = Math.sqrt(distance / from.distanceToSqr(to));
        return shellVisible(rotation, from.subtract(center), to.subtract(center), t) ? nearest : null;
    }

    private static double intersect(Mesh mesh, OpenPoseStack inv, Vec3 from, Vec3 to) {
        var a = point(inv, from);
        var direction = point(inv, to).subtract(a);
        double best = Double.POSITIVE_INFINITY;
        for (var tri : mesh.faces) {
            var e1=tri.b.subtract(tri.a); var e2=tri.c.subtract(tri.a);
            var h=direction.cross(e2);
            double det=e1.dot(h);
            if (Math.abs(det)<1e-10) continue;
            var rel=a.subtract(tri.a);
            double u=rel.dot(h)/det;
            if(u<0 || u>1) continue;
            var q=rel.cross(e1);
            double v=direction.dot(q)/det;
            if(v<0 || u+v>1) continue;
            double t=e2.dot(q)/det;
            if(t>=0 && t<=1 && t<best) best=t;
        }
        return best;
    }
}
