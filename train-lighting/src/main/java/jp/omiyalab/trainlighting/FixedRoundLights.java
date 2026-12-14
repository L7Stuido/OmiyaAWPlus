package jp.omiyalab.trainlighting;

import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/** Only the render thread owns entries and GL slots. Workers see a detached lamp-local scene. */
final class FixedRoundLights implements AutoCloseable {
    private static final int LIVE=-1, CLEAR=-2;
    private static final Comparator<Cabin> ANCHOR_ORDER=Comparator.comparingLong((Cabin c) -> c.anchor.getBlockPos().asLong())
            .thenComparingInt(System::identityHashCode);
    private final HashMap<Object,Lamp> lamps=new HashMap<>();
    private final FixedLampAtlas atlas=new FixedLampAtlas();
    private ThreadPoolExecutor workers;
    private long frame;
    private long pointSubmitted=-1;

    // The mode is also stored in the lighting table: complete, moving doors over a static map, or full live tracing.
    record Result(int slot,int mode,int pointOwner) {
        Result(int slot,int mode) { this(slot,mode,-1); }
    }
    private static final Result TRACE = new Result(CLEAR,2);
    private static final class Lamp {
        long seen;
        final CachedMap base=new CachedMap(), neighbours=new CachedMap();
        CachedMap combined=new CachedMap(), previous=new CachedMap();
        FixedLampBake.Snapshot observed;
        long observedSince;
    }
    private static final class CachedMap {
        long changed;
        FixedLampBake.Snapshot scene;
        Future<int[]> work;
        int slot=LIVE;
        boolean ready;
        boolean point;
        float cone=-1,rangeScale=1;
    }

    int texture() { return atlas.texture(); }
    void beginFrame() { frame++; OcclusionBodies.beginFrame(); }

    // Keep a loaded, switched-off lamp's completed path for its next switch-on.
    void touch(Object module) {
        var lamp=lamps.get(module);
        if (lamp!=null) lamp.seen=frame;
    }

    // A world source and a passing train have different reference frames. During
    // relative motion use a single current ray, then bake once the scene settles.
    Result resolvePoint(net.minecraft.core.BlockPos key,Matrix4f pose,float radius,List<Cabin> cabins,boolean doorsEnabled) {
        return resolvePoint(key,pose,radius,cabins,doorsEnabled,false);
    }

    Result resolvePoint(net.minecraft.core.BlockPos key,Matrix4f pose,float radius,List<Cabin> cabins,boolean doorsEnabled,boolean independent) {
        var lamp=lamps.computeIfAbsent(key, ignored -> new Lamp());
        lamp.seen=frame;
        var map=lamp.base;
        map.point=true;
        var scene=snapshot(pose,radius,0,null,cabins,doorsEnabled,null);
        setScene(map,scene);
        update(map);
        return map.ready && map.slot!=LIVE ? new Result(map.slot,0,independent ? pointOwner(scene) : -1) : TRACE;
    }

    // Zero means only world occluders, a positive id means only that body plus the world.
    // If several bodies share the map, a body receiver needs a filtered ray.
    static int pointOwner(FixedLampBake.Snapshot scene) {
        int owner=0;
        for (var hull:scene.hulls()) owner=mergeOwner(owner,OcclusionBodies.id(hull.body()));
        for (var door:scene.doors()) owner=mergeOwner(owner,DoorOcclusion.ownerId(door));
        for (var glass:scene.glass()) owner=mergeOwner(owner,OcclusionBodies.id(glass.body()));
        return owner;
    }

    private static int mergeOwner(int current,int next) {
        if (current==0) return next;
        if (next==0 || current==next) return current;
        return -1;
    }

    Result resolve(Object module,Matrix4f lampToWorld,float radius,float lens,List<Cabin> cabins,boolean doorsEnabled) {
        return resolve(module,lampToWorld,radius,lens,cabins,doorsEnabled,false);
    }

    Result resolve(Object module,Matrix4f lampToWorld,float radius,float lens,List<Cabin> cabins,boolean doorsEnabled,boolean previewRange) {
        return resolve(module,lampToWorld,radius,lens,null,cabins,doorsEnabled,previewRange);
    }

    Result resolve(Object module,Matrix4f lampToWorld,float radius,float lens,LocalLights.RectLens rectangle,
                   List<Cabin> cabins,boolean doorsEnabled,boolean previewRange) {
        return resolve(module,lampToWorld,radius,lens,rectangle,cabins,doorsEnabled,previewRange,null);
    }

    Result resolve(Object module,Matrix4f lampToWorld,float radius,float lens,LocalLights.RectLens rectangle,
                   List<Cabin> cabins,boolean doorsEnabled,boolean previewRange,LocalLights.Transform owner) {
        return resolve(module,lampToWorld,radius,lens,rectangle,cabins,doorsEnabled,previewRange,owner,false);
    }

    Result resolve(Object module,Matrix4f lampToWorld,float radius,float lens,LocalLights.RectLens rectangle,
                   List<Cabin> cabins,boolean doorsEnabled,boolean previewRange,LocalLights.Transform owner,boolean independent) {
        return resolve(module,lampToWorld,radius,lens,rectangle,cabins,doorsEnabled,previewRange,owner,independent,-1,1);
    }

    Result resolve(Object module,Matrix4f lampToWorld,float radius,float lens,LocalLights.RectLens rectangle,
                   List<Cabin> cabins,boolean doorsEnabled,boolean previewRange,LocalLights.Transform owner,boolean independent,
                   float cone,float rangeScale) {
        if (previewRange) {
            // Keep the saved map until the wrench applies its edited reach. The preview
            // traces the current paths, then one bake follows the confirmed setting.
            touch(module);
            return TRACE;
        }
        var scene=snapshot(lampToWorld,radius,lens,rectangle,cabins,doorsEnabled,independent ? owner : null);
        var lamp=lamps.computeIfAbsent(module, key -> new Lamp());
        if(lamp.base.cone!=cone || lamp.base.rangeScale!=rangeScale) {
            release(lamp);
            for (var map:List.of(lamp.base,lamp.combined,lamp.previous,lamp.neighbours)) { map.cone=cone; map.rangeScale=rangeScale; }
        }
        lamp.seen=frame;
        if (owner!=null && owner!=LocalLights.WORLD) {
            int hullMask=0;
            for (var hull:scene.hulls()) if (!LocalLights.sameBody(hull.body(),owner))
                hullMask |= 16 << Math.min(hull.renderIndex(),2);
            var ownDoors=scene.doors().stream().filter(p -> DoorOcclusion.mountedOn(p,owner.bodyId())).toList();
            var ownGlass=scene.glass().stream().filter(p -> LocalLights.sameBody(p.body(),owner)).toList();
            boolean foreignDoors=ownDoors.size()!=scene.doors().size();
            boolean foreignGlass=ownGlass.size()!=scene.glass().size();
            if (hullMask!=0 || foreignDoors || foreignGlass) {
                int bodyId=OcclusionBodies.id(owner);
                // These integers travel through a float texel. Keep the exact legacy
                // path for scenes whose body id cannot fit along with the flags.
                if (bodyId<32768) {
                    var ownHulls=scene.hulls().stream().filter(h -> LocalLights.sameBody(h.body(),owner)).toList();
                    var local=new FixedLampBake.Snapshot(radius,lens,rectangle,ownHulls,ownDoors,ownGlass);
                    var cached=resolveLocal(lamp,local);
                    setScene(lamp.neighbours,scene);
                    if (frame-lamp.neighbours.changed>=4 && cached.mode()==0) update(lamp.neighbours);
                    if (lamp.neighbours.ready && lamp.neighbours.slot!=LIVE) return new Result(lamp.neighbours.slot,0);
                    if (cached.mode()==2) return TRACE;
                    int flags=hullMask | (foreignGlass ? 256 : 0);
                    if (foreignDoors || cached.mode()==1) flags|=128;
                    // When our own doors are animated the local base excludes them.
                    if (cached.mode()==1) flags|=1;
                    return new Result(cached.slot(),(bodyId<<9)|flags);
                }
            }
        }
        if (lamp.neighbours.scene!=null) release(lamp.neighbours);
        return resolveLocal(lamp,scene);
    }

    private Result resolveLocal(Lamp lamp,FixedLampBake.Snapshot scene) {
        boolean hasDoors=!scene.doors().isEmpty();
        var staticScene=hasDoors ? new FixedLampBake.Snapshot(scene.radius(),scene.lensRadius(),scene.rectangle(),scene.hulls(),List.of(),scene.glass()) : scene;
        setScene(lamp.base,staticScene);
        // A door-only change keeps the completed hull/glass map and never queues another base bake.
        update(lamp.base);
        if (hasDoors && lamp.base.ready) {
            if (!same(lamp.combined.scene,scene) && same(lamp.previous.scene,scene)) {
                var swap=lamp.previous; lamp.previous=lamp.combined; lamp.combined=swap;
            }
            if (same(lamp.combined.scene,scene)) {
                lamp.observed=null;
                update(lamp.combined);
                if (lamp.combined.ready && lamp.combined.slot!=LIVE) return new Result(lamp.combined.slot,0);
            } else if (DoorOcclusion.INSTANCE.justSettled(scene.doors())) {
                var swap=lamp.previous; lamp.previous=lamp.combined; lamp.combined=swap;
                setScene(lamp.combined,scene);
                update(lamp.combined,true);
                lamp.observed=null;
            } else if (!same(lamp.observed,scene)) {
                lamp.observed=scene;
                lamp.observedSince=frame;
            } else if (frame-lamp.observedSince>=3) {
                var swap=lamp.previous; lamp.previous=lamp.combined; lamp.combined=swap;
                setScene(lamp.combined,scene);
            }
        } else {
            lamp.observed=null;
        }
        if (lamp.base.ready && lamp.base.slot!=LIVE) return new Result(lamp.base.slot,hasDoors ? 1 : 0);
        return TRACE;
    }

    private void setScene(CachedMap map,FixedLampBake.Snapshot scene) {
        if (same(map.scene,scene)) return;
        cancel(map);
        map.scene=scene;
        map.changed=frame;
        map.ready=false;
        if (scene.hulls().isEmpty() && scene.doors().isEmpty() && scene.glass().isEmpty()) {
            releaseSlot(map);
            map.slot=CLEAR;
            map.ready=true;
        }
    }

    private void update(CachedMap map) {
        update(map,false);
    }
    private void update(CachedMap map,boolean justSettled) {
        if (map.ready || frame==map.changed && !justSettled) return;
        if (map.work==null) {
            if (map.point && (frame-map.changed<4 || pointSubmitted==frame ||
                    map.slot<0 && !atlas.hasPointSpace() || workers!=null && workers.getQueue().size()>=4)) return;
            if (workers==null) {
                int n=Math.max(1,Math.min(4,Runtime.getRuntime().availableProcessors()/2));
                workers=new ThreadPoolExecutor(n,n,15,TimeUnit.SECONDS,new LinkedBlockingQueue<>(),r -> {
                    var thread=new Thread(r,"Omiya fixed lamp bake");
                    thread.setDaemon(true);
                    return thread;
                });
                workers.allowCoreThreadTimeOut(true);
            }
            var immutable=map.scene;
            if (map.point) pointSubmitted=frame;
            float cone=map.cone,scale=map.rangeScale;
            map.work=workers.submit(() -> {
                int[] words=FixedLampBake.bake(immutable);
                FixedSurfaceMap.bake(immutable,words,cone,scale);
                return words;
            });
            return;
        }
        if (!map.work.isDone()) return;
        try {
            map.slot=atlas.upload(map.slot,map.work.get());
        } catch (ExecutionException ex) {
            LogUtils.getLogger().warn("Cannot bake fixed disk lamp; using live lighting",ex.getCause());
            releaseSlot(map);
            map.slot=LIVE;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return;
        } catch (CancellationException ex) {
            map.work=null;
            return;
        }
        map.work=null;
        map.ready=true;
    }

    private static FixedLampBake.Snapshot snapshot(Matrix4f lampToWorld,float radius,float lens,LocalLights.RectLens rectangle,
                                                  List<Cabin> cabins,boolean doorsEnabled,LocalLights.Transform owner) {
        float reach=radius+lens+.16f;
        var center=new Vec3(lampToWorld.m30(),lampToWorld.m31(),lampToWorld.m32());
        var affected=new ArrayList<Integer>();
        for (int i=0;i<cabins.size();i++) {
            var cabin=cabins.get(i);
            if (LocalLights.allowsOccluder(owner,cabin.body) && cabin.touchesShell(center,reach)) affected.add(i);
        }
        // The rendering list is ordered by camera distance, which changes even
        // when the car and its lights stand still.
        affected.sort(Comparator.comparing(cabins::get,ANCHOR_ORDER));
        var hulls=new ArrayList<FixedLampBake.Hull>(affected.size());
        for (int index:affected) {
            var cabin=cabins.get(index);
            hulls.add(new FixedLampBake.Hull(cabin.volume,cabin.worldToGrid.mul(lampToWorld,new Matrix4f()),cabin.body,index));
        }

        var lo=center.toVector3f().sub(reach,reach,reach);
        var hi=center.toVector3f().add(reach,reach,reach);
        var doors=doorsEnabled?DoorOcclusion.INSTANCE.fieldPoses(lampToWorld,lo,hi,owner):List.<DoorOcclusion.FieldPose>of();
        if (!doors.isEmpty()) doors.removeIf(p -> !inRange(p.lo(),p.hi(),reach));
        var glass=StainedGlass.INSTANCE.fieldParts(lampToWorld,lo,hi,owner);
        if (!glass.isEmpty()) glass.removeIf(p -> {
            var toLamp=p.toBlock().invertAffine(new Matrix4f());
            var low=new Vector3f();
            var high=new Vector3f();
            for (var box:p.boxes()) {
                toLamp.transformAab((float)box.minX,(float)box.minY,(float)box.minZ,
                        (float)box.maxX,(float)box.maxY,(float)box.maxZ,low,high);
                if (inRange(low,high,reach)) return false;
            }
            return true;
        });
        return new FixedLampBake.Snapshot(radius,lens,rectangle,hulls,doors,glass);
    }
    private static boolean inRange(Vector3f lo,Vector3f hi,float radius) {
        float x=Math.max(0,Math.max(lo.x,-hi.x)),y=Math.max(0,Math.max(lo.y,-hi.y)),z=Math.max(0,Math.max(lo.z,-hi.z));
        return x*x+y*y+z*z<=radius*radius;
    }

    private static boolean same(FixedLampBake.Snapshot a,FixedLampBake.Snapshot b) {
        if (a==null || Math.abs(a.radius()-b.radius())>.0001f || Math.abs(a.lensRadius()-b.lensRadius())>.0001f ||
                a.hulls().size()!=b.hulls().size() || !java.util.Objects.equals(a.rectangle(),b.rectangle())) return false;
        for (int i=0;i<a.hulls().size();i++) {
            var h=a.hulls().get(i);
            var k=b.hulls().get(i);
            if (h.volume()!=k.volume() || !sameHullPose(h.toGrid(),k.toGrid())) return false;
        }
        boolean sameDoors=a.doors().isEmpty() ? b.doors().isEmpty() : DoorOcclusion.samePoses(a.doors(),b.doors());
        return sameDoors && StainedGlass.same(a.glass(),b.glass());
    }

    private static boolean sameHullPose(Matrix4f a,Matrix4f b) {
        // Camera-relative float translations lose precision when the whole car is far away.
        // Compare against the original bake, so a real incremental displacement accumulates.
        for (int axis=0;axis<3;axis++) {
            if (Math.abs(a.get(3,axis)-b.get(3,axis))>.00025f) return false;
            for (int column=0;column<3;column++)
                if (Math.abs(a.get(column,axis)-b.get(column,axis))>.000025f) return false;
        }
        return true;
    }

    private void cancel(CachedMap map) {
        if (map.work!=null) {
            map.work.cancel(true);
            workers.remove((Runnable)map.work);
            map.work=null;
        }
    }

    private void release(CachedMap map) {
        cancel(map);
        releaseSlot(map);
        map.scene=null;
        map.slot=LIVE;
        map.ready=false;
    }

    private void releaseSlot(CachedMap map) {
        if (map.point) atlas.releasePoint(map.slot); else atlas.release(map.slot);
    }

    private void release(Lamp lamp) {
        release(lamp.base);
        release(lamp.combined);
        release(lamp.previous);
        lamp.observed=null;
        release(lamp.neighbours);
    }

    void endFrame() {
        lamps.values().removeIf(lamp -> {
            if (lamp.seen==frame) return false;
            release(lamp);
            return true;
        });
    }

    @Override public void close() {
        lamps.values().forEach(this::release);
        lamps.clear();
        if (workers!=null) workers.shutdownNow();
        workers=null;
        atlas.close();
        frame=0;
    }
}
