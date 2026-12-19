package jp.omiyalab.trainlighting;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.irisshaders.iris.uniforms.SystemTimeUniforms;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.phys.Vec3;
import net.neoforged.fml.ModList;
import org.joml.Vector4f;
import org.joml.Matrix4f;
import org.joml.Vector3f;

public final class LocalLights {
    public static final int CABINS = 2;
    private static final org.joml.Matrix4f ABSENT = new org.joml.Matrix4f().zero();
    private static final java.util.IdentityHashMap<net.minecraft.world.level.block.entity.BlockEntity,Cabin> cached = new java.util.IdentityHashMap<>();
    private static final List<Cabin> nearby = new ArrayList<>();
    public static org.joml.Matrix4f matrix(int i) { update(); return i<nearby.size() ? nearby.get(i).worldToCabin : ABSENT; }
    public static org.joml.Matrix4f previous(int i) {
        update();
        return i<nearby.size() && nearby.get(i).moving ? nearby.get(i).previous : ABSENT;
    }
    public static int fieldAtlas() { update(); return cabinAtlas.texture(); }
    public static int texture(int slot) { update(); return cabinAtlas.legacyTexture(slot); }
    public static int cabinTable() { update(); return cabinAtlas.table(); }
    public static int cabinCount() { update(); return cabinAtlas.count(); }
    public static org.joml.Matrix4f grid(int i) {
        update();
        return i<nearby.size() && nearby.get(i).shellTexture!=0 ? nearby.get(i).worldToGrid : ABSENT;
    }
    public static int hullTexture(int i) { update(); return i<nearby.size()?nearby.get(i).shellTexture:0; }
    public static int dz(int i) { update(); return i<nearby.size()&&nearby.get(i).dz?1:0; }
    public static int shellOwner(int slot) {
        update();
        return slot < nearby.size() ? OcclusionBodies.id(nearby.get(slot).body) : 0;
    }
    public record RectLens(float halfLength,float halfWidth) {
        // Each ray starts at the centre of one quadrant of the emitting surface.
        float sampleReach() { return .5f*(float)Math.hypot(halfLength,halfWidth); }
        float sampleX(int i) { return ((i&1)==0 ? -.5f : .5f)*halfLength; }
        float sampleY(int i) { return ((i&2)==0 ? -.5f : .5f)*halfWidth; }
    }
    public record Slot(Vector4f position, Vector4f color, Vector4f beam, float lensRadius, boolean vanillaLight,
                       int shellSlot, LampClearance clearance, int fixedSlot, Vector3f fixedXAxis, int fixedMode,
                       float pointRangeScale,int body,RectLens rectangle) {
        public Slot(Vector4f position,Vector4f color,Vector4f beam,float lensRadius,boolean vanillaLight,
                    int shellSlot,LampClearance clearance,int fixedSlot,Vector3f fixedXAxis,int fixedMode,float pointRangeScale,int body) {
            this(position,color,beam,lensRadius,vanillaLight,shellSlot,clearance,fixedSlot,fixedXAxis,fixedMode,pointRangeScale,body,null);
        }
        public Slot(Vector4f position,Vector4f color,Vector4f beam,float lensRadius,boolean vanillaLight,
                    int shellSlot,LampClearance clearance,int fixedSlot,Vector3f fixedXAxis,int fixedMode,float pointRangeScale) {
            this(position,color,beam,lensRadius,vanillaLight,shellSlot,clearance,fixedSlot,fixedXAxis,fixedMode,pointRangeScale,-1);
        }
        public Slot(Vector4f position,Vector4f color,Vector4f beam,float lensRadius,boolean vanillaLight,
                    int shellSlot,LampClearance clearance,int fixedSlot,Vector3f fixedXAxis,int fixedMode) {
            this(position,color,beam,lensRadius,vanillaLight,shellSlot,clearance,fixedSlot,fixedXAxis,fixedMode,1f);
        }
        public Slot(Vector4f position,Vector4f color,Vector4f beam,float lensRadius,boolean vanillaLight,
                    int shellSlot,LampClearance clearance,int fixedSlot,Vector3f fixedXAxis) {
            this(position,color,beam,lensRadius,vanillaLight,shellSlot,clearance,fixedSlot,fixedXAxis,0);
        }
        public Slot(Vector4f position,Vector4f color,Vector4f beam,float lensRadius,boolean vanillaLight,
                    int shellSlot,LampClearance clearance) {
            this(position,color,beam,lensRadius,vanillaLight,shellSlot,clearance,-1,DEFAULT_X);
        }
        public Slot(Vector4f position,Vector4f color,Vector4f beam,float lensRadius,boolean vanillaLight) {
            this(position,color,beam,lensRadius,vanillaLight,-1,LampClearance.NONE);
        }
    }
    private static final Vector3f DEFAULT_X = new Vector3f(1,0,0);
    interface Transform {
        Vec3 point(Vec3 local,float partial);
        default java.util.UUID bodyId() { return null; }
    }
    static final Transform WORLD = (local, partial) -> local;
    private static final it.unimi.dsi.fastutil.ints.IntArrayList lampOwners=new it.unimi.dsi.fastutil.ints.IntArrayList();

    // A null owner requests every body. Mounted lights always see world geometry.
    static boolean allowsOccluder(Transform owner,Transform obstacle) {
        return owner==null || obstacle==null || obstacle==WORLD || sameBody(owner,obstacle);
    }

    static boolean sameBody(Transform a,Transform b) {
        if (a==b) return true;
        if (a==null || b==null) return false;
        var id=a.bodyId();
        return id!=null && id.equals(b.bodyId());
    }
    private record Panel(net.minecraft.world.level.block.entity.BlockEntity entity, Transform transform) {}
    private static final OpticalSources sources = new OpticalSources();
    private static final WorldBlockLights worldSelection=new WorldBlockLights(sources);
    private static final WorldLightField worldField=new WorldLightField();
    private static int worldCount;
    private static final List<Panel> panels = new ArrayList<>();
    private static final java.util.Map<java.util.UUID, WindowLight> windows = new java.util.LinkedHashMap<>();
    private static final java.util.Map<java.util.UUID, jp.omiyalab.trainlighting.vehicle.PlacedDoors> cars = new java.util.HashMap<>();
    private static final WindowAtlas windowAtlas=new WindowAtlas();
    public static int windowTexture() { update(); return windowAtlas.texture(); }
    private static int projections;
    public static int projectionCount() { update(); return projections; }

    // A whole row of powered strips contributes one soft ground footprint per car.
    private static final class WindowLight {
        private final Transform body;
        private final List<Vec3> lights=new ArrayList<>();
        private java.util.concurrent.CompletableFuture<?> bake;
        private int count;
        private float power;
        private Vec3 point;
        private float radius;
        WindowLight(Transform body) { this.body=body; }
        void add(Vec3 center,float brightness) {
            if (count==lights.size()) {
                lights.add(center);
                point=null;
            } else if (!lights.get(count).equals(center)) {
                lights.set(count,center);
                point=null;
            }
            count++;
            power+=brightness;
        }
        void project(float partial) {
            if (count==0) return;
            if (point==null || count!=lights.size()) {
                lights.subList(count,lights.size()).clear();
                Vec3 min=lights.getFirst(),max=min;
                for (Vec3 lamp:lights) {
                    min=new Vec3(Math.min(min.x,lamp.x),Math.min(min.y,lamp.y),Math.min(min.z,lamp.z));
                    max=new Vec3(Math.max(max.x,lamp.x),Math.max(max.y,lamp.y),Math.max(max.z,lamp.z));
                }
                point=min.lerp(max,.5);
                radius=(float)(max.z-min.z)*.5f+5.25f;
                bake=null;
            }
            var car=cars.get(body.bodyId());
            boolean near=PackCoordinates.volumes && car!=null && body.point(point,partial).distanceToSqr(camera)<96*96;
            if (near && bake==null) bake=windowAtlas.request(car,point,radius-1.5,lights);
            if (power>0) {
                int slot=near && !Boolean.getBoolean("omiya.analyticWindows") ? windowAtlas.slot(bake) : -1;
                projectGround(body,point,partial,0xffedcf,.48f*power/count,radius,new Vec3(0,0,1),-7f-slot);
            }
            count=0;
            power=0;
        }
    }

    static boolean projectedCar(Transform body) {
        return anchored && PackCoordinates.ground && windows.containsKey(body.bodyId());
    }

    static void poweredStrip(Transform body,Vec3 center,float brightness) {
        var row=windows.get(body.bodyId());
        if (row!=null) row.add(center,brightness);
    }
    private static final List<Slot> slots = new ArrayList<>();
    private static final List<Slot> mountedSlots = new ArrayList<>();
    private static final LampBodyFrames bodyFrames=new LampBodyFrames();
    private static final Slot EMPTY = new Slot(new Vector4f(), new Vector4f(), new Vector4f(), 0, false);
    private static ClientLevel lastLevel;
    private static long scanTick = Long.MIN_VALUE;
    private static long lastTrace;
    private static final boolean TRACE = Boolean.getBoolean("omiya.lightTrace");
    private static int lastFrame = -1;
    private static Vec3 camera = Vec3.ZERO;
    private static Vec3 tableOrigin = Vec3.ZERO;
    private static boolean anchored;
    private static Vec3 scanCenter = Vec3.ZERO;
    private static final LightTable lightTable = new LightTable();
    private static final CabinAtlas cabinAtlas = new CabinAtlas();
    private static final ExtraShells extraShells = new ExtraShells();
    private static final FixedRoundLights fixedLamps = new FixedRoundLights();
    public static int fixedLampTexture() { update(); return fixedLamps.texture(); }
    public static int extraShellCount() { update(); return extraShells.count(); }
    public static int extraShellPoses() { update(); return extraShells.poseTexture(); }
    public static int extraShellVoxels() { update(); return extraShells.voxelTexture(); }
    private static final boolean HAS_DOORS = ModList.get().isLoaded("omiyadoors");
    private static final boolean HAS_WORKSHOP = ModList.get().isLoaded("armourers_workshop");
    private static final boolean HAS_PANELS = ModList.get().isLoaded("reverser_addon") && ModList.get().isLoaded("dashpanels");
    private static final boolean HAS_SABLE = ModList.get().isLoaded("sable"), HAS_CREATE = ModList.get().isLoaded("create");
    private static boolean doorShadows;

    public static int doorTexture() { update(); return HAS_DOORS ? DoorOcclusion.INSTANCE.poses.texture : 0; }
    public static int doorMeshes() { update(); return HAS_DOORS ? DoorOcclusion.INSTANCE.geometry.texture : 0; }
    public static int doorCount() { update(); return doorShadows ? DoorOcclusion.INSTANCE.count : 0; }
    public static int sunDoorCount() { update(); return doorShadows && lastLevel!=null ? DoorOcclusion.INSTANCE.sunCount : 0; }
    public static Vector3f sunDoorMin() { update(); return DoorOcclusion.INSTANCE.sunLo; }
    public static Vector3f sunDoorMax() { update(); return DoorOcclusion.INSTANCE.sunHi; }
    public static Matrix4f changedDoorLights() {
        update();
        return doorShadows && lastLevel!=null ? DoorOcclusion.INSTANCE.changedLights : ABSENT;
    }
    public static int glassTexture() { update(); return StainedGlass.INSTANCE.table.texture; }
    public static int glassCount() { update(); return StainedGlass.INSTANCE.count; }

    public static Slot get(int index) {
        update();
        return index < slots.size() ? slots.get(index) : EMPTY;
    }

    public static int lightTexture() {
        update();
        return lightTable.texture();
    }

    public static int lightCount() {
        update();
        return lightTable.count();
    }

    public static int gridEnabled() { update(); return lightTable.gridEnabled() ? 1 : 0; }
    public static int worldLightCount() { update(); return Math.min(worldCount,lightTable.count()); }
    static boolean drawOwners() { return PackCoordinates.anchored() && (!PackCoordinates.worldLighting || PackCoordinates.independentBodies); }
    static boolean independentDrawOwners() { return PackCoordinates.anchored() && PackCoordinates.independentBodies; }
    static boolean bodyOnlyMode() { return PackCoordinates.anchored() && !PackCoordinates.worldLighting; }
    public static int bodyTableBase() { update(); return lightTable.bodyTableBase(); }
    public static int lightOwnerBase() { update(); return lightTable.ownerTableBase(); }
    public static Vector3f tableOffset() { update(); return camera.subtract(tableOrigin).toVector3f(); }
    public static Vector3f fieldCamera() { update(); return worldField.camera(camera); }
    public static boolean displaySurface() {
        return GaugeBacklight.activeOnSurface() && PackCoordinates.anchored() && PackCoordinates.staticField;
    }

    private static final class PackCoordinates {
        private static net.irisshaders.iris.shaderpack.programs.ProgramSet last;
        private static boolean supported;
        private static boolean worldLighting,pointMaps,bodyOcclusion,independentBodies,externalLamps,staticField,ground,volumes;

        static boolean anchored() {
            var pack=net.irisshaders.iris.Iris.getCurrentPack().orElse(null);
            if (pack==null) return false;
            var programs=pack.getProgramSet(net.irisshaders.iris.Iris.getCurrentDimension());
            if (programs!=last) {
                var passes=programs.getComposite(net.irisshaders.iris.shaderpack.loading.ProgramArrayId.Composite);
                String shader=passes.length>2 && passes[2]!=null ? passes[2].getFragmentSource().orElse("") : "";
                supported=shader.contains("omiyaTableOffset") && shader.contains("omiyaBodyTableBase");
                pointMaps=shader.contains("omiyaWorldPoint");
                staticField=shader.contains("omiyaFieldCamera");
                bodyOcclusion=shader.contains("omiyaBodyOcclusion");
                externalLamps=shader.contains("omiyaExternalLamp");
                ground=shader.contains("omiyaProjectionCount");
                volumes=shader.contains("omiyaWindowAtlas");
                var options=pack.getShaderPackOptions();
                independentBodies=options.getOptionSet().isBooleanOption("OMIYA_INDEPENDENT_BODIES")
                        && options.getOptionValues().getBooleanValueOrDefault("OMIYA_INDEPENDENT_BODIES");
                worldLighting=!options.getOptionSet().isBooleanOption("OMIYA_WORLD_LIGHTING")
                        || options.getOptionValues().getBooleanValueOrDefault("OMIYA_WORLD_LIGHTING");
                last=programs;
            }
            return supported;
        }
    }

    private static Vec3 blockOrigin(Vec3 camera) {
        return new Vec3(Math.floor(camera.x/16)*16, Math.floor(camera.y/16)*16, Math.floor(camera.z/16)*16);
    }

    private static void update() {
        var mc = Minecraft.getInstance();
        var level = mc.level;
        int frame = SystemTimeUniforms.COUNTER.getAsInt();
        if (level == lastLevel && frame == lastFrame) return;
        try (var unpack=new LightTextureUpload()) {
            lastFrame = frame;
            camera = mc.gameRenderer.getMainCamera().getPosition();
            boolean useAnchor = level!=null && PackCoordinates.anchored();
            if (!useAnchor) tableOrigin=camera;
            else if (!anchored || level!=lastLevel || tableOrigin.distanceToSqr(camera)>128*128) tableOrigin=blockOrigin(camera);
            anchored=useAnchor;
            slots.clear();
            projections=0;
            lampOwners.clear();
            worldCount=0;
            worldSelection.begin(camera);
            mountedSlots.clear();
            bodyFrames.clear();
            if (level != lastLevel) {
                scanTick = Long.MIN_VALUE;
                lastLevel = level;
                lightTable.close();
                cabinAtlas.close();
                worldField.close();
                extraShells.close();
                fixedLamps.close();
                StainedGlass.INSTANCE.close();
                BlockOpticsIndex.clear();
                if (HAS_DOORS) DoorOcclusion.INSTANCE.closeTextures();
                cached.values().forEach(Cabin::close);
                cached.clear();
                nearby.clear();
                sources.clear(Long.MIN_VALUE);
                panels.clear();
                windows.clear();
                cars.clear();
                windowAtlas.close();
            }
            windowAtlas.beginFrame();
            fixedLamps.beginFrame();
            BodyDraw.litCabins.clear();
            if (level != null) {
                doorShadows = HAS_DOORS && DoorOcclusion.INSTANCE.enabled();
                if (doorShadows) {
                    jp.omiyalab.trainlighting.vehicle.VehicleDoorShadows.prepare(level,
                            mc.getTimer().getGameTimeDeltaPartialTick(false), DoorOcclusion.INSTANCE);
                    DoorOcclusion.INSTANCE.prepare(camera);
                }
                long tick = level.getGameTime();
                if (scanTick == Long.MIN_VALUE || tick < scanTick || tick - scanTick >= 8 ||
                        (Mth.floor(camera.x) >> 4) != (Mth.floor(scanCenter.x) >> 4) ||
                        (Mth.floor(camera.z) >> 4) != (Mth.floor(scanCenter.z) >> 4)) {
                    scan(level);
                    scanTick = tick;
                    scanCenter = camera;
                }
                sources.refresh(tick,HAS_PANELS);
                float partial = mc.getTimer().getGameTimeDeltaPartialTick(false);
                var glass = StainedGlass.INSTANCE;
                glass.begin(camera, partial);
                for (var block : sources.filters()) {
                    for (var filter : block.glass())
                        glass.add(block.transform(), block.pos(), List.of(filter.box()), filter.rgb());
                }
                nearby.removeIf(c -> c.anchor.isRemoved());
                for (var cabin : nearby) {
                    cabin.locate(camera,partial);
                    cabin.updateModelDoors(doorShadows,independentOwner(cabin.body));
                }
                nearby.sort(Comparator.comparingDouble(c -> c.distance));
                boolean worldEnabled=anchored && PackCoordinates.worldLighting;
                worldField.update(sources,camera,tick,worldEnabled && PackCoordinates.staticField);
                if (worldEnabled && !PackCoordinates.staticField) collectWorldLights(glass,level);
                worldCount=slots.size();
                for (var block : sources.mountedEntries()) {
                    for (var emitter : block.sample().emitters()) {
                        var position = emitter.point().add(Vec3.atLowerCornerOf(block.pos()));
                        var normal = emitter.normal();
                        boolean directed = normal.lengthSqr() > 0;
                        add(block.transform(), position, partial, emitter.rgb(), emitter.level() / 15f * emitter.weight(),
                                emitter.level() * .55f, directed ? normal : null, directed ? 0 : -1,
                                0, block.transform() == WORLD, true,false);
                    }
                }
                for (var panel : panels) {
                    if (!panel.entity.isRemoved() && (!anchored || PackCoordinates.worldLighting || panel.transform!=WORLD))
                        PanelLights.collect(panel.entity, panel.transform, partial);
                }
                if (PackCoordinates.ground) for (var row:windows.values()) row.project(partial);
                for (int i=0; i<Math.min(CABINS,nearby.size()); i++) nearby.get(i).uploadShell();
                if (TRACE && System.nanoTime()-lastTrace>250_000_000L) {
                    lastTrace=System.nanoTime();
                    System.out.println("[omiya.emitters] regular="+(slots.size()-projections)+" projected="+projections
                            +" cabins="+BodyDraw.litCabins.size()+" world="+worldEnabled+" ground="+PackCoordinates.ground);
                }
            }
            fixedLamps.endFrame();
            lightTable.upload(slots,mountedSlots,bodyFrames.poses,anchored,
                    anchored && PackCoordinates.independentBodies ? lampOwners : null);
            extraShells.update(nearby,slots, camera.subtract(tableOrigin));
            cabinAtlas.update(nearby,worldField);
            if (level != null) StainedGlass.INSTANCE.upload();
            if (HAS_DOORS && doorShadows && level != null) DoorOcclusion.INSTANCE.upload();
        }
    }

    private static void scan(ClientLevel level) {
        nearby.clear();
        windows.clear();
        cars.clear();
        sources.beginScan(level.getGameTime());
        panels.clear();
        int centerX = Mth.floor(camera.x) >> 4;
        int centerZ = Mth.floor(camera.z) >> 4;
        // Use the complete client-loaded window. There is no separate vehicle or lamp
        // distance cap here. getChunkNow returns null for slots that have not arrived or
        // have already unloaded, so unloaded chunks remain the only collection boundary.
        // The light shader still applies each lamp's physical radius when shading.
        int radius = Math.max(2, Minecraft.getInstance().options.renderDistance().get() + 1);
        for (int cx = centerX - radius; cx <= centerX + radius; ++cx) {
            for (int cz = centerZ - radius; cz <= centerZ + radius; ++cz) {
                var chunk = level.getChunkSource().getChunkNow(cx, cz);
                if (chunk != null) collectChunk(chunk, WORLD);
            }
        }
        if (ModList.get().isLoaded("sable")) MovingLights.collect(level);
        if (ModList.get().isLoaded("create")) CreatePanelLights.collect(level);
        sources.endScan(centerX,centerZ);
        cached.values().removeIf(c -> { if (nearby.contains(c)) return false; c.close(); return true; });
    }

    private static void collectWorldLights(StainedGlass glass,ClientLevel level) {
        if (sources.worldSections().isEmpty()) return;
        if (HAS_SABLE) MovingLights.selectWorldLights(level,worldSelection);
        if (HAS_CREATE) CreatePanelLights.selectWorldLights(worldSelection);
        for (var cabin:nearby) cabin.selectWorldLights(worldSelection);
        if (doorShadows) DoorOcclusion.INSTANCE.selectWorldLights(worldSelection);
        glass.selectWorldLights(worldSelection);
        var relativeOrigin=tableOrigin.subtract(camera);
        for (var block:worldSelection.selected()) {
            for (var lamp:block.worldSlots(tableOrigin)) {
                var p=lamp.position();
                var relative=relativeOrigin.add(p.x,p.y,p.z);
                boolean reachesDoor=doorShadows && DoorOcclusion.INSTANCE.intersects(relative,p.w+.001f);
                if (PackCoordinates.pointMaps) {
                    var pose=new Matrix4f().translation((float)relative.x,(float)relative.y,(float)relative.z);
                    var map=fixedLamps.resolvePoint(block.pos(),pose,p.w,nearby,reachesDoor,PackCoordinates.independentBodies);
                    var phase=new Vector4f(PackCoordinates.independentBodies ? map.pointOwner() : 0,0,0,-2f-worldSelection.blend(block));
                    lamp=new Slot(p,lamp.color(),phase,0,true,WorldBlockLights.POINT,lamp.clearance(),
                            map.mode()==0 ? map.slot() : -1,DEFAULT_X);
                } else lamp=new Slot(p,lamp.color(),lamp.beam(),0,true);
                slots.add(lamp);
                if (PackCoordinates.independentBodies) lampOwners.add(0);
                mountedSlots.add(lamp);
            }
        }
    }

    static void trackOptics(BlockGetter view, BlockPos pos, Transform transform) {
        sources.discover(view,pos,transform,HAS_PANELS);
    }

    static void watchOpticalView(BlockGetter view, Transform transform) { sources.watch(view,transform); }
    public static void opticalBlockChanged(LevelChunk chunk, BlockPos pos) { sources.changed(chunk,pos); }
    public static void opticalBlockChanged(BlockGetter view, BlockPos pos) { sources.changed(view,pos); }
    public static void opticalChunkReplaced(LevelChunk chunk) {
        sources.replaced(chunk);
        if (sources.watches(chunk)) scanTick=Long.MIN_VALUE;
    }

    static void trackPanel(net.minecraft.world.level.block.entity.BlockEntity be,Transform transform) {
        panels.add(new Panel(be,transform));
        var id=transform.bodyId();
        if (id!=null && !windows.containsKey(id) && PanelLights.hasBakedStrips(be))
            windows.put(id,new WindowLight(transform));
    }

    static void collectChunk(LevelChunk chunk, Transform transform) {
        sources.watch(chunk,transform);
        if (transform!=WORLD)
            for (var pos : BlockOpticsIndex.candidates(chunk)) trackOptics(chunk.getLevel(), pos, transform);
        for (var be : chunk.getBlockEntities().values()) {
            if (transform.bodyId()!=null && be instanceof jp.omiyalab.trainlighting.vehicle.PlacedDoors.Holder holder
                    && holder.omiya$doors()!=null && holder.omiya$doors().owner==be)
                cars.put(transform.bodyId(),holder.omiya$doors());
            if (HAS_PANELS && PanelLights.isPanel(be)) {
                trackPanel(be, transform);
            }
            trackCabin(be, transform);
        }
    }

    static void trackCabin(net.minecraft.world.level.block.entity.BlockEntity be, Transform transform) {
        if (!HAS_WORKSHOP || be == null) return;
        var mount = CabinMount.resolve(be);
        if (mount == null) return;
        var volume = mount.volume().getNow(null);
        if (volume == null && mount.dzMount() == null) return;
        var cabin = cached.computeIfAbsent(be, Cabin::new);
        cabin.configure(mount, volume);
        cabin.body = transform;
        nearby.add(cabin);
    }

    static void touchRoundLamp(Object module) { fixedLamps.touch(module); }

    private static Transform independentOwner(Transform body) {
        return anchored && PackCoordinates.independentBodies && body!=WORLD ? body : null;
    }

    static boolean externalPanelLights(Transform body) {
        return independentOwner(body)!=null && PackCoordinates.externalLamps;
    }

    private static void addSlot(Slot world,Transform transform,Vec3 point,Vec3 direction,Vector3f tangent,float partial,boolean external) {
        slots.add(world);
        if (anchored && PackCoordinates.independentBodies) {
            int owner=OcclusionBodies.id(transform);
            lampOwners.add(external ? -owner : owner);
        }
        var mount=anchored ? bodyFrames.get(transform,point,partial,tableOrigin) : null;
        if (mount==null) {
            mountedSlots.add(world);
            return;
        }
        var beam=direction==null ? world.beam : new Vector4f((float)direction.x,(float)direction.y,(float)direction.z,world.beam.w);
        mountedSlots.add(new Slot(mount.point(point,world.position.w),world.color,beam,world.lensRadius,
                world.vanillaLight,world.shellSlot,world.clearance,world.fixedSlot,tangent,world.fixedMode,world.pointRangeScale,mount.index(),world.rectangle));
    }

    // Reuse the indexed light table and the existing per-body pose. The reserved
    // beam tags bypass disk shadow maps, door rays and the cabin volume.
    static void projectGround(Transform body,Vec3 local,float partial,int rgb,float intensity,float radius,Vec3 axis,float tag) {
        var center=body.point(local,partial);
        var normal=body.point(local.add(axis),partial).subtract(center).normalize();
        var color=new Vector4f(CabinField.linear(rgb>>16),CabinField.linear(rgb>>8),CabinField.linear(rgb),intensity);
        var beam=new Vector4f(normal.toVector3f(),tag);
        addSlot(new Slot(tablePosition(center,radius),color,beam,0,false),body,local,axis,DEFAULT_X,partial,true);
        projections++;
    }

    static void addRotorLamp(Transform transform, Vec3 local, float partial, int rgb, float intensity,
                             Vec3 direction, float cone, float rangeScale,boolean external) {
        var center = transform.point(local,partial);
        var offset = center.subtract(camera);
        var axis = transform.point(local.add(direction),partial).subtract(center).normalize();
        float radius = 15f * rangeScale;
        if (doorShadows) DoorOcclusion.INSTANCE.intersects(offset,radius,external ? null : independentOwner(transform));
        var position = tablePosition(center,radius);
        var color = new Vector4f(CabinField.linear(rgb>>16),CabinField.linear(rgb>>8),CabinField.linear(rgb),intensity*.5f);
        // Both lobes share one rotating pivot. Keep live tracing for every aperture.
        var beam = new Vector4f((float)axis.x,(float)axis.y,(float)axis.z,cone);
        var reverse = new Vector4f(-beam.x,-beam.y,-beam.z,cone);
        // Actual clearance slots are 0 and 1. Earlier packs simply trace both tagged beams.
        addSlot(new Slot(position,color,reverse,0,false,ROTOR_FIRST,LampClearance.NONE,-1,DEFAULT_X,0,rangeScale),
                transform,local,direction.reverse(),DEFAULT_X,partial,external);
        addSlot(new Slot(position,color,beam,0,false,ROTOR_SECOND,LampClearance.NONE,-1,DEFAULT_X,0,rangeScale),
                transform,local,direction,DEFAULT_X,partial,external);
    }

    private static final int ROTOR_FIRST = 2, ROTOR_SECOND = 3;

    static void addRoundLamp(Object module,Transform transform,Vec3 local,float partial,int rgb,float intensity,
                             float radius,Vec3 normal,Vec3 tangent,float lensRadius,float cone,float rangeScale,
                             boolean previewRange,boolean revelation,boolean external) {
        addFixedLamp(module,transform,local,partial,rgb,intensity,radius,normal,tangent,lensRadius,null,cone,rangeScale,previewRange,revelation,external);
    }

    static void addRectLamp(Object module,Transform transform,Vec3 local,float partial,int rgb,float intensity,
                            float radius,Vec3 normal,Vec3 tangent,float halfLength,float halfWidth,float cone,float rangeScale,
                            boolean previewRange,boolean revelation,boolean external) {
        var rectangle=new RectLens(halfLength,halfWidth);
        if (!revelation) {
            var side=normal.cross(tangent).normalize();
            for (int i=0;i<4;i++) {
                var point=local.add(tangent.scale(rectangle.sampleX(i))).add(side.scale(rectangle.sampleY(i)));
                add(transform,point,partial,rgb,.25f*intensity,radius,normal,cone,0,false,false,external);
            }
            return;
        }
        addFixedLamp(module,transform,local,partial,rgb,intensity,radius,normal,tangent,rectangle.sampleReach(),rectangle,
                cone,rangeScale,previewRange,true,external);
    }

    private static void addFixedLamp(Object module,Transform transform,Vec3 local,float partial,int rgb,float intensity,
                             float radius,Vec3 normal,Vec3 tangent,float lensRadius,RectLens rectangle,float cone,float rangeScale,
                             boolean previewRange,boolean revelation,boolean external) {
        var center=transform.point(local,partial);
        var offset=center.subtract(camera);
        var z=transform.point(local.add(normal),partial).subtract(center).normalize();
        var side=transform.point(local.add(tangent),partial).subtract(center);
        var x=side.subtract(z.scale(z.dot(side))).normalize();
        if (!revelation || x.lengthSqr()<.99 || z.lengthSqr()<.99 || lensRadius<=0f) {
            add(transform,local,partial,rgb,intensity,radius,normal,cone,lensRadius,false,false,external);
            return;
        }
        var y=z.cross(x);
        var basis=new Matrix4f((float)x.x,(float)x.y,(float)x.z,0,
                (float)y.x,(float)y.y,(float)y.z,0,(float)z.x,(float)z.y,(float)z.z,0,
                (float)offset.x,(float)offset.y,(float)offset.z,1);
        var owner=external ? null : independentOwner(transform);
        var fixed=fixedLamps.resolve(module,basis,radius,lensRadius,rectangle,nearby,doorShadows,previewRange,
                PackCoordinates.bodyOcclusion ? transform : null,owner!=null,cone,rangeScale);
        if (doorShadows) DoorOcclusion.INSTANCE.includeChangedLight(offset,radius+lensRadius+.16f,owner);
        // A world fixture may need a receiver-specific trace even with a complete shared map.
        boolean worldTrace=anchored && PackCoordinates.independentBodies && transform==WORLD && fixed.slot()>=0;
        if ((fixed.mode()!=0 || worldTrace) && doorShadows)
            DoorOcclusion.INSTANCE.intersects(offset,radius+lensRadius+.16f,owner);
        // Group bounds, cell lookup and the receiver's first sphere test include every quadrant.
        var position=tablePosition(center,rectangle==null ? radius : radius+lensRadius);
        var colour=new Vector4f(CabinField.linear(rgb>>16),CabinField.linear(rgb>>8),CabinField.linear(rgb),intensity);
        var beam=new Vector4f((float)z.x,(float)z.y,(float)z.z,cone);
        // The receiver normalizes the lamp tangent for the disk basis. Its length
        // carries the distance scale in every fixed lighting mode, including live tracing.
        var scaledXAxis=x.toVector3f().mul(rangeScale);
        var localX=tangent.subtract(normal.scale(tangent.dot(normal))).normalize().toVector3f().mul(rangeScale);
        addSlot(new Slot(position,colour,beam,lensRadius,false,-1,LampClearance.NONE,fixed.slot(),scaledXAxis,fixed.mode(),1f,-1,rectangle),
                transform,local,normal,localX,partial,external);
    }

    static void addPanelLight(Transform transform, Vec3 local, float partial, int rgb, float intensity, float radius,
                              Vec3 direction, float cone,boolean external) {
        add(transform,local,partial,rgb,intensity,radius,direction,cone,0,false,false,external);
    }

    private static void add(Transform transform, Vec3 local, float partial, int rgb, float intensity, float radius,
                            Vec3 direction, float cone, float lensRadius, boolean vanillaLight, boolean blockSource,boolean external) {
        var center = transform.point(local,partial);
        var delta = center.subtract(camera);
        // An illuminated door can move independently of the hull. Keep this source's
        // full path on the GPU so its old baked contribution cannot shine through.
        var owner=external ? null : independentOwner(transform);
        boolean crossesDoor = doorShadows && DoorOcclusion.INSTANCE.intersects(delta,radius,owner);
        // The cabin atlas sums all eligible channels. A cross-body lamp needs its own table
        // slot so other panels sharing that atlas keep their original receiver filter.
        if (!external && !blockSource && !crossesDoor && !StainedGlass.INSTANCE.intersects(delta,radius,owner) && (direction == null || cone == 0)) {
            Cabin touched=null;
            boolean multipleShells=false;
            for (var cabin:nearby) {
                if (!allowsOccluder(owner,cabin.body) || !cabin.touchesShell(delta,radius)) continue;
                if (touched!=null) { multipleShells=true; break; }
                touched=cabin;
            }
            if (!multipleShells) {
                for (var cabin:nearby)
                    if ((touched==null || cabin==touched) && cabin.body==transform
                            && cabin.add(local,rgb,intensity,radius,direction)) return;
            }
        }
        if (intensity <= .001f) return;
        var position = tablePosition(center,radius);
        var color = new Vector4f(CabinField.linear(rgb >> 16), CabinField.linear(rgb >> 8), CabinField.linear(rgb), intensity);
        var beam = new Vector4f(0,0,0,-1);
        if (direction != null) {
            var axis = transform.point(local.add(direction),partial).subtract(center).normalize();
            beam.set((float)axis.x,(float)axis.y,(float)axis.z,cone);
        }
        if (!blockSource && (direction==null || cone<=0)) {
            for (int i=0;i<Math.min(CABINS,nearby.size());i++) {
                var cabin=nearby.get(i);
                if (cabin.body!=transform) continue;
                var box=cabin.clearance(local);
                if (box!=LampClearance.NONE) {
                    addSlot(new Slot(position,color,beam,lensRadius,vanillaLight,i,box),transform,local,
                            direction==null ? null : direction.normalize(),DEFAULT_X,partial,external);
                    return;
                }
            }
        }
        addSlot(new Slot(position, color, beam, lensRadius, vanillaLight),transform,local,
                direction==null ? null : direction.normalize(),DEFAULT_X,partial,external);
    }

    private static Vector4f tablePosition(Vec3 world,float radius) {
        return new Vector4f((float)(world.x-tableOrigin.x),(float)(world.y-tableOrigin.y),(float)(world.z-tableOrigin.z),radius);
    }
}
