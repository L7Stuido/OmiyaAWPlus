package jp.omiyalab.trainlighting.vehicle;

import java.util.*;
import jp.omiyalab.omiyadoors.animation.VehicleDoorState;
import moe.plushie.armourers_workshop.core.blockentity.SkinnableBlockEntity;
import moe.plushie.armourers_workshop.core.math.OpenVector3f;
import moe.plushie.armourers_workshop.core.skin.Skin;
import moe.plushie.armourers_workshop.core.data.DataDomain;
import moe.plushie.armourers_workshop.core.data.DataManager;
import moe.plushie.armourers_workshop.api.core.IDataSerializerKey;
import moe.plushie.armourers_workshop.api.core.IDataCodec;
import moe.plushie.armourers_workshop.core.skin.door.*;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.*;
import net.minecraft.world.phys.shapes.*;
import net.neoforged.fml.ModList;

/** Attached only to a parent AW block. Coordinates at the public boundary are Sable storage positions. */
public final class PlacedDoors {
    public static final ThreadLocal<Player> SABLE_COLLISION_PLAYER=new ThreadLocal<>();
    public static final ThreadLocal<Boolean> SABLE_NONPLAYER_COLLISION=new ThreadLocal<>();
    public static final IDataSerializerKey<Boolean> PRESENT=IDataSerializerKey.create("OmiyaDoorsPresent",IDataCodec.BOOL,false);
    public static final IDataSerializerKey<CompoundTag> PORTS = IDataSerializerKey.create(
            "OmiyaDoorPorts", moe.plushie.armourers_workshop.core.utils.ExtraCodecs.COMPOUND_TAG, null);
    public interface Holder extends IntegratedDoorEndpoint {
        int omiya$driverSeat();
        int omiya$rearDriverSeat();
        PlacedDoors omiya$doors();
        boolean omiya$hasDoorCells();
        void omiya$refreshDoors();
        void omiya$receiveMotion(long tick, CompoundTag motion);
    }

    private record Binding(VehicleDoorModel model, CompoundTag config) {}
    private static final Map<Skin, List<Binding>> SHARED = new WeakHashMap<>();
    private record DefaultModel(Object settings, VehicleDoorModel model) {}
    private static final Map<Skin, DefaultModel> DEFAULTS = new WeakHashMap<>();

    public static synchronized VehicleDoorModel defaultModel(Skin skin) {
        if (skin == null) return null;
        Object settings = skin.properties().get(IntegratedDoorCatalog.CONFIG);
        var cached = DEFAULTS.get(skin);
        if (cached != null && cached.settings == settings) return cached.model;
        var model = model(skin, IntegratedDoorSnapshot.readTag(skin.properties()));
        DEFAULTS.put(skin, new DefaultModel(settings, model));
        return model;
    }

    public static synchronized VehicleDoorModel model(Skin skin, CompoundTag config) {
        if (skin == null) return null;
        var entries = SHARED.computeIfAbsent(skin, ignored -> new ArrayList<>());
        for (var binding : entries) if (binding.config.equals(config)) return binding.model;
        VehicleDoorModel model;
        try {
            var catalog = IntegratedDoorCatalog.from(skin);
            model = catalog.isEmpty() && !PlayerSolid.present(skin.parts()) && !PlayerSolid.present(skin.parts(),PlayerSolid.SEAT_KEY)
                    ? null : new VehicleDoorModel(skin, catalog, config);
        } catch (RuntimeException badModel) {
            moe.plushie.armourers_workshop.init.ModLog.warn("Skipping invalid vehicle door geometry for {}", skin.customName(), badModel);
            model = null;
        }
        if (entries.size() >= 16) entries.removeFirst();
        entries.add(new Binding(model, config.copy()));
        return model;
    }

    public final VehicleDoorModel model;
    public final SkinnableBlockEntity owner;
    public final VehicleDoorState state;
    public final Skin skin;
    final String databaseSkinId;
    public final CompoundTag config;
    private OpenVector3f rotation;
    private final Map<BlockPos,BlockPos> modelCells = new HashMap<>();
    private final Map<BlockPos,List<String>> ports = new HashMap<>();
    private final Map<BlockPos,List<VehicleDoorModel.Port>> portBoxes = new HashMap<>();
    private final Map<String, BlockPos> doorPorts = new HashMap<>();
    private final Map<String,Map<BlockPos,Boolean>> levels = new HashMap<>();
    private final Map<String,Integer> lastOutput = new HashMap<>();
    private boolean restored;
    private final Map<BlockPos,BitSetDiscreteVoxelShape> shellMasks = new HashMap<>();
    private final Map<VehicleDoorModel.Mesh,VehicleDoorModel.GeometrySample> geometry = new IdentityHashMap<>();
    private final Map<BlockPos,BlockPos> occupiedCells=new HashMap<>();
    private final Map<BlockPos,BitSetDiscreteVoxelShape> fixedSolids=new HashMap<>();
    private final Map<VehicleDoorModel.SolidPart,VehicleDoorModel.SolidSample> solidSamples=new IdentityHashMap<>();
    private AABB pickBounds;
    private final Map<String,AABB> travelBounds = new HashMap<>();
    private record Combined(VoxelShape base,VoxelShape leaf,VoxelShape result) {}
    private final Map<BlockPos,Combined> sharedCollision=new HashMap<>(), sharedOutline=new HashMap<>();
    public synchronized VoxelShape sharedShape(BlockPos pos,boolean outline,VoxelShape base) {
        var leaf=shape(pos,outline);
        if (leaf==null || leaf.isEmpty()) return base;
        if (base.isEmpty() || base==leaf) return leaf;
        var cache=outline ? sharedOutline : sharedCollision;
        var previous=cache.get(pos);
        if(previous!=null && previous.base==base && previous.leaf==leaf) return previous.result;
        var combined=Shapes.joinUnoptimized(base,leaf,BooleanOp.OR);
        cache.put(pos.immutable(),new Combined(base,leaf,combined));
        return combined;
    }
    private long cachedTick = Long.MIN_VALUE;
    private final Map<BlockPos,VoxelShape> cachedShapes=new HashMap<>();
    private final Map<BlockPos,VoxelShape> cachedOutlines=new HashMap<>();

    public static PlacedDoors load(SkinnableBlockEntity owner, Skin skin) {
        if (skin == null || !owner.isParent()) return null;
        var config = configuration(owner, skin);
        if (config == null) return null;
        var model = model(skin, config);
        if (model == null || model.placementCells().isEmpty()) return null;
        var vehicle = new PlacedDoors(owner, skin, model, config);
        if (owner.getLevel() != null && owner.getLevel().isClientSide() && (!model.doors.isEmpty() || model.hasSeats()))
            VehicleDoorShadows.loaded(vehicle);
        return vehicle;
    }

    /** Only older blueprints lack the port list. Their DB variant is already present after ZIP install. */
    public static Skin readLegacyDatabaseSkin(String identifier) {
        if (!DataDomain.isDatabase(identifier)) return null;
        String id = DataDomain.getPath(identifier);
        if (!id.matches("[A-Za-z0-9_-]+")) return null;
        var db = DataManager.getInstance();
        if (!db.isConnected()) return null;
        try {
            return db.loadSkin(id);
        } catch (Exception e) {
            moe.plushie.armourers_workshop.init.ModLog.warn("Could not read legacy vehicle door ports for {}", identifier, e);
            return null;
        }
    }

    public static CompoundTag configuration(SkinnableBlockEntity owner, Skin skin) {
        var properties = owner.getProperties();
        if (properties == null || !properties.containsKey(IntegratedDoorCatalog.CONFIG)) properties=skin.properties();
        try {
            return IntegratedDoorSnapshot.readTag(properties);
        } catch (IllegalArgumentException badConfig) {
            moe.plushie.armourers_workshop.init.ModLog.warn("Skipping invalid vehicle door configuration at {}", owner.getBlockPos(), badConfig);
            return null;
        }
    }

    private PlacedDoors(SkinnableBlockEntity owner,Skin skin, VehicleDoorModel model, CompoundTag config) {
        this.owner=owner; this.skin=skin; this.model=model;
        String identifier = owner.getSkin().identifier();
        databaseSkinId = DataDomain.isDatabase(identifier) ? identifier : null;
        this.config=config;
        state=model.newState();
        state.listen((door,tick,position,open,paused,start) ->
                VehicleDoorSounds.changed(owner,door,tick,position,open,paused,start));
        configurePlacement();
    }

    private synchronized void configurePlacement() {
        var newRotation=SkinnableBlockEntity.getRotations(owner.getBlockState());
        if (newRotation.equals(rotation)) return;
        rotation=newRotation;
        shellMasks.clear();
        geometry.clear();
        travelBounds.clear();
        invalidateShapes();
        modelCells.clear(); ports.clear();
        occupiedCells.clear(); fixedSolids.clear(); solidSamples.clear();
        pickBounds=null;
        var anchor=owner.getBlockPos();
        portBoxes.clear();
        doorPorts.clear();
        model.portBoxes(rotation).forEach((offset, boxes) -> portBoxes.put(anchor.offset(offset),
                boxes.stream().map(p -> new VehicleDoorModel.Port(p.door(), p.box().move(anchor), p.groups())).toList()));
        for(var cell:model.placementCells()) {
            var offset=VehicleDoorModel.rotate(Vec3.atLowerCornerOf(cell),rotation);
            var pos = anchor.offset((int)Math.round(offset.x),(int)Math.round(offset.y),(int)Math.round(offset.z));
            occupiedCells.put(pos,cell);
            if (!model.cells().contains(cell) && !model.seatCell(cell)) continue;
            var bounds=new AABB(pos);
            pickBounds=pickBounds==null ? bounds : pickBounds.minmax(bounds);
            if (!model.cells().contains(cell)) continue;
            modelCells.put(pos,cell);
            for (String door : model.doorsAtCell(cell)) travelBounds.merge(door,new AABB(pos),AABB::minmax);
        }
        model.ports(rotation).forEach((door,offset)->{
            var port=anchor.offset(offset);
            doorPorts.put(door,port);
            var groupIds=ports.computeIfAbsent(port,unused->new ArrayList<>());
            for(var group:model.groups) if(group.doors().contains(door) && !groupIds.contains(group.id())) groupIds.add(group.id());
        });
        lastOutput.clear();
        levels.clear();
        restored=false;
    }

    public boolean sharedCell(BlockPos pos) { configurePlacement(); return occupiedCells.containsKey(pos); }

    public boolean doorCell(BlockPos pos) { configurePlacement(); return modelCells.containsKey(pos); }

    public List<String> groupsAt(BlockPos port) {
        configurePlacement();
        return ports.getOrDefault(port,List.of());
    }

    public List<VehicleDoorModel.Port> portBoxes(BlockPos port) {
        configurePlacement();
        return portBoxes.getOrDefault(port, List.of());
    }

    public record CableHit(BlockPos port, String door) {}

    public CableHit cableHit(BlockPos clicked, Player player) {
        var marker = pickPort(clicked, player);
        if (marker != null) return new CableHit(clicked.immutable(), marker.door());
        var eye = player.getEyePosition();
        var end = eye.add(player.getLookAngle().scale(player.blockInteractionRange()));
        var center = owner.getBlockPos().getCenter();
        var leaf = model.pick(state, VehicleDoorSync.animationTick(owner.getLevel()), rotation,
                storage(eye).subtract(center), storage(end).subtract(center));
        if (leaf == null || leaf.isSeat() || !visible(player,eye,end,leaf.t())) return null;
        var port = doorPorts.get(leaf.door());
        return port == null ? null : new CableHit(port,leaf.door());
    }

    public VehicleDoorModel.Port pickPort(BlockPos port, Player player) {
        var candidates = portBoxes(port);
        if (candidates.isEmpty()) return null;
        var eye = player.getEyePosition();
        var end = eye.add(player.getLookAngle().scale(player.blockInteractionRange()));
        var from = storage(eye);
        var to = storage(end);
        var hit = model.pickPort(candidates, from, to, rotation, owner.getBlockPos().getCenter());
        if (hit == null || hit.box().contains(from)) return hit;
        var point = hit.box().clip(from, to).orElseThrow();
        double t = Math.sqrt(from.distanceToSqr(point) / from.distanceToSqr(to));
        return visible(player, eye, end, t) ? hit : null;
    }

    public void input(BlockPos port,String group,Integer value) {
        var level=owner.getLevel();
        if (level==null || level.isClientSide || !groupsAt(port).contains(group)) return;
        var inputs=levels.computeIfAbsent(group,unused->new HashMap<>());
        if(value==null) inputs.remove(port); else inputs.put(port,value>0);
        if (inputs.isEmpty()) levels.remove(group);
        if (restored && state.input(group, combined(group), level.getGameTime())) changed();
    }

    private Boolean combined(String group) {
        var inputs = levels.get(group);
        if (inputs == null) return null;
        boolean inverted = model.groups.stream().anyMatch(g -> g.id().equals(group) && g.inverted());
        return inverted ? !inputs.containsValue(false) : inputs.containsValue(true);
    }

    public int closedSignal(String group) {
        configurePlacement();
        return restored ? state.closedSignal(group) : 0;
    }

    public void tick() {
        var level=owner.getLevel();
        if (level==null || level.isClientSide) return;
        configurePlacement();
        if (!restored) {
            ports.forEach((pos,groups)->groups.forEach(group->IntegratedDoorEndpoint.restore(level,pos,group)));
            var initial = new HashMap<String, Boolean>();
            for (var group : levels.keySet()) initial.put(group, combined(group));
            boolean moved = state.restoreInputs(initial, level.getGameTime());
            restored = true;
            if (moved) changed();
            else publish();
        }
        if (state.moving() && state.tick(level.getGameTime(),this::obstructed)) changed();
    }

    /**
     * Server parent ticks also handle surface state and assembly recovery. A
     * restored vehicle with no moving door has no door work to perform until a
     * cable or manual input changes its state.
     */
    public boolean needsServerTick() {
        return !restored || state.moving();
    }

    public void manual(String door, Player player) {
        if (state.manual(door, owner.getLevel().getGameTime())) {
            changed();
            return;
        }
        var controllers = model.groups.stream().filter(group -> !group.manual() && group.doors().contains(door))
                .map(group -> model.groupNames.get(group.id())).toList();
        if (!controllers.isEmpty()) player.displayClientMessage(net.minecraft.network.chat.Component.literal(
                "此门由线路统一控制 · " + String.join("、", controllers)), true);
    }

    private void changed() {
        invalidateShapes();
        owner.setChanged();
        VehicleDoorSync.send(this);
        publish();
    }

    public synchronized void restoreMotion(CompoundTag data,long tick) {
        state.restore(data,tick);
        invalidateShapes();
    }

    public synchronized void synchronizeMotion(CompoundTag data,long tick) {
        if (state.synchronize(data,tick)) invalidateShapes();
    }

    public CompoundTag motionSample(long now) {
        var data=state.save(now);
        data.putLong("OmiyaMotionRevision",state.poseRevision());
        return data;
    }

    private void publish() {
        var level=owner.getLevel();
        if(level==null || level.isClientSide || !restored) return;
        for(var group:model.groups) {
            int signal=state.closedSignal(group.id());
            if(Objects.equals(lastOutput.put(group.id(),signal),signal)) continue;
            for(var port:ports.entrySet()) if(port.getValue().contains(group.id()))
                IntegratedDoorEndpoint.publish(level,port.getKey(),group.id(),signal);
        }
    }

    public void withdrawRemovedOutputs(PlacedDoors replacement) {
        var level = owner.getLevel();
        if (level == null || level.isClientSide) return;
        ports.forEach((pos, groups) -> {
            var current = replacement == null ? List.<String>of() : replacement.groupsAt(pos);
            for (String group : groups) if (!current.contains(group))
                IntegratedDoorEndpoint.publish(level, pos, group, 0);
        });
    }

    public boolean obstructed(String door,double current,double next) {
        var level=owner.getLevel();
        if(level==null) return false;
        var travel = travelBounds.get(door);
        if (travel == null) return false;
        var players = level.getEntitiesOfClass(Player.class,worldBox(travel.inflate(.01)),p -> p.isAlive() && !p.isSpectator());
        if (players.isEmpty()) return false;
        var a=model.leafCollision(door,current,true,rotation);
        var b=model.leafCollision(door,next,true,rotation);
        var mid=model.leafCollision(door,(current+next)*.5,true,rotation);
        for(int i=0;i<a.size();i++) {
            var storage=a.get(i).minmax(b.get(i)).minmax(mid.get(i)).move(owner.getBlockPos().getCenter());
            var world=worldBox(storage);
            for (var player : players) if (world.intersects(player.getBoundingBox())) return true;
        }
        return false;
    }

    public static PlacedDoors at(net.minecraft.world.level.BlockGetter level,BlockPos pos) {
        if(!(level.getBlockEntity(pos) instanceof SkinnableBlockEntity block)) {
            var shared = level instanceof Level world ? DoorOverlap.parent(world,pos) : null;
            return shared instanceof Holder holder ? holder.omiya$doors() : null;
        }
        var parent=block.getParent();
        if (!(parent instanceof Holder holder)) return null;
        var vehicle=holder.omiya$doors();
        // The parent anchor remains addressable for saved state and wiring. Child
        // cells only enter the vehicle path when they contain an actual door or a
        // marked player-solid part. Decorative AW cells must keep vanilla targeting.
        return vehicle != null && (block == parent || vehicle.sharedCell(pos)) ? vehicle : null;
    }

    Set<BlockPos> interactionCells() {
        if (!model.hasSeats()) return modelCells.keySet();
        var cells = new HashSet<>(modelCells.keySet());
        occupiedCells.forEach((position,cell) -> { if (model.seatCell(cell)) cells.add(position); });
        return cells;
    }

    List<SeatCube> seats() {
        configurePlacement();
        return model.seats(rotation);
    }

    Set<BlockPos> sharedCells() {
        configurePlacement();
        return Set.copyOf(occupiedCells.keySet());
    }

    VehicleDoorModel.Hit pickLocal(Vec3 from, Vec3 to, double now) {
        configurePlacement();
        if (pickBounds==null || !pickBounds.contains(from) && pickBounds.clip(from,to).isEmpty()) return null;
        var center=owner.getBlockPos().getCenter();
        return model.pick(state, now, rotation, from.subtract(center), to.subtract(center));
    }

    public VehicleDoorModel.Hit pick(Player player,double now) {
        var from=player.getEyePosition();
        var to=from.add(player.getLookAngle().scale(player.blockInteractionRange()+.01));
        var hit=pickLocal(storage(from),storage(to),now);
        return hit != null && (owner.getLevel().isClientSide() || visible(player,from,to,hit.t())) ? hit : null;
    }

    VoxelShape residentOutline(BlockPos pos, Player player, VehicleDoorModel.Hit door) {
        var level = owner.getLevel();
        VoxelShape resident;
        var previous = IGNORED_OUTLINE.get();
        IGNORED_OUTLINE.set(owner);
        try {
            resident = level.getBlockState(pos).getShape(level,pos,CollisionContext.of(player));
        } finally {
            if (previous == null) IGNORED_OUTLINE.remove(); else IGNORED_OUTLINE.set(previous);
        }
        var eye = player.getEyePosition();
        var from = storage(eye);
        var to = storage(eye.add(player.getLookAngle().scale(player.blockInteractionRange()+.01)));
        var hit = resident.clip(from,to,pos);
        if (hit == null) return Shapes.empty();
        double t = Math.sqrt(from.distanceToSqr(hit.getLocation()) / from.distanceToSqr(to));
        if (door != null && door.t() < t) return Shapes.empty();
        var center = owner.getBlockPos().getCenter();
        return model.shellVisible(rotation,from.subtract(center),to.subtract(center),t) ? resident : Shapes.empty();
    }

    boolean visible(Player player, Vec3 from, Vec3 to, double fraction) {
        var end=from.lerp(to,Math.max(0,fraction-0.00001));
        // Sable recreates ClipContext on projection. Scope the exclusion to this synchronous trace.
        var previous=IGNORED_OUTLINE.get();
        IGNORED_OUTLINE.set(owner);
        try {
            var obstruction=owner.getLevel().clip(new net.minecraft.world.level.ClipContext(from,end,
                    net.minecraft.world.level.ClipContext.Block.OUTLINE,net.minecraft.world.level.ClipContext.Fluid.NONE,player));
            return obstruction.getType()==HitResult.Type.MISS;
        } finally {
            if(previous==null) IGNORED_OUTLINE.remove(); else IGNORED_OUTLINE.set(previous);
        }
    }

    public static final ThreadLocal<Boolean> PICK_EQUIPMENT=new ThreadLocal<>();
    public static final ThreadLocal<SkinnableBlockEntity> IGNORED_OUTLINE=new ThreadLocal<>();

    public synchronized VoxelShape shape(BlockPos pos, boolean outline) {
        configurePlacement();
        var cell=outline ? modelCells.get(pos) : occupiedCells.get(pos);
        if(cell==null) return outline ? null : Shapes.empty();
        var now=VehicleDoorSync.animationTick(owner.getLevel());
        if (state.moving() && cachedTick!=now) {
            invalidateShapes();
            cachedTick=now;
        }
        var cache=outline?cachedOutlines:cachedShapes;
        var existing=cache.get(pos);
        if(existing!=null) return existing;
        var boxes=model.boxes(cell,rotation,state,now,outline,geometry);
        var delta=owner.getBlockPos().getCenter().subtract(Vec3.atLowerCornerOf(pos));
        var bits = outline ? new BitSetDiscreteVoxelShape(shellMasks.computeIfAbsent(pos.immutable(), unused -> {
            var mask = CellShape.emptyMask();
            for (var box : model.shellBoxes(cell,rotation)) CellShape.fill(mask,box.move(delta));
            return mask;
        })) : new BitSetDiscreteVoxelShape(fixedSolids.computeIfAbsent(pos.immutable(),unused -> {
            var mask=CellShape.emptyMask();
            model.fillMarked(cell,rotation,state,now,delta,false,solidSamples,mask);
            return mask;
        }));
        if (!outline) model.fillMarked(cell,rotation,state,now,delta,true,solidSamples,bits);
        if (boxes!=null) for (var box : boxes) CellShape.fill(bits,box.move(delta));
        if (outline) for (var port : portBoxes.getOrDefault(pos,List.of()))
            CellShape.fill(bits,port.box().move(-pos.getX(),-pos.getY(),-pos.getZ()));
        VoxelShape result = bits.isEmpty() ? Shapes.empty() : new CellShape(bits);
        cache.put(pos.immutable(),result);
        return result;
    }

    // Bound the vanilla broad phase. The click still has to intersect an actual animated triangle.
    private static final class CellShape extends ArrayVoxelShape {
        private static final int SIZE = 16;
        private static final double[] GRID = java.util.stream.IntStream.rangeClosed(0,SIZE)
                .mapToDouble(i -> (double)i/SIZE).toArray();
        CellShape(BitSetDiscreteVoxelShape bits) { super(bits,GRID,GRID,GRID); }
        static BitSetDiscreteVoxelShape emptyMask() { return new BitSetDiscreteVoxelShape(SIZE,SIZE,SIZE); }
        static void fill(BitSetDiscreteVoxelShape bits, AABB box) {
            int x0 = Math.max(0,(int)Math.floor(box.minX*SIZE)), x1 = Math.min(SIZE,(int)Math.ceil(box.maxX*SIZE));
            int y0 = Math.max(0,(int)Math.floor(box.minY*SIZE)), y1 = Math.min(SIZE,(int)Math.ceil(box.maxY*SIZE));
            int z0 = Math.max(0,(int)Math.floor(box.minZ*SIZE)), z1 = Math.min(SIZE,(int)Math.ceil(box.maxZ*SIZE));
            for (int x=x0;x<x1;x++) for (int y=y0;y<y1;y++) for (int z=z0;z<z1;z++) bits.fill(x,y,z);
        }
    }

    private synchronized void invalidateShapes() {cachedShapes.clear();cachedOutlines.clear();}

    private Vec3 storage(Vec3 world) {
        if(!ModList.get().isLoaded("sable")) return world;
        return SableFrame.storage(owner,world);
    }

    private AABB worldBox(AABB box) {
        if(!ModList.get().isLoaded("sable")) return box;
        return SableFrame.worldBox(owner,box);
    }

    private static final class SableFrame {
        static Vec3 storage(SkinnableBlockEntity owner, Vec3 world) {
            var sub=dev.ryanhcode.sable.Sable.HELPER.getContaining(owner.getLevel(),owner.getBlockPos());
            return sub==null?world:sub.logicalPose().transformPositionInverse(world);
        }
        static AABB worldBox(SkinnableBlockEntity owner,AABB box) {
            var sub=dev.ryanhcode.sable.Sable.HELPER.getContaining(owner.getLevel(),owner.getBlockPos());
            if(sub==null)return box;
            AABB result=null;
            for(int i=0;i<8;i++){
                var point=sub.logicalPose().transformPosition(new Vec3((i&1)==0?box.minX:box.maxX,(i&2)==0?box.minY:box.maxY,(i&4)==0?box.minZ:box.maxZ));
                var single=new AABB(point,point);
                result=result==null?single:result.minmax(single);
            }
            return result;
        }
    }
}
