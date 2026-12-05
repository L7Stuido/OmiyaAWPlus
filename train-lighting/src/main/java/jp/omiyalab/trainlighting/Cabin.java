package jp.omiyalab.trainlighting;

import java.util.HashMap;
import java.util.Map;
import moe.plushie.armourers_workshop.core.blockentity.SkinnableBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

final class Cabin implements AutoCloseable {
    final BlockEntity anchor;
    LocalLights.Transform body;
    private static final boolean TRACE = Boolean.getBoolean("omiya.lightTrace");
    private long lastTrace;
    private final CabinField field = new CabinField();
    private final Map<org.joml.Vector3i,LampClearance> clearances = new java.util.LinkedHashMap<>(16,.75f,true) {
        protected boolean removeEldestEntry(Map.Entry<org.joml.Vector3i,LampClearance> entry) {
            return size()>128;
        }
    };
    final Map<CabinField.Source,CabinField.Light> lights = new HashMap<>();
    final Matrix4f worldToCabin = new Matrix4f();
    private final Matrix4f cabinToWorld = new Matrix4f();
    private final Quaternionf rotation = new Quaternionf();
    final Matrix4f previous = new Matrix4f().zero();
    private Vec3 lastCamera;
    boolean moving;
    double distance;
    final Vector3f lightingMin = new Vector3f(), lightingMax = new Vector3f();

    final Matrix4f worldToGrid = new Matrix4f();
    ShellVolume volume;
    int shellTexture;
    boolean dz;
    void configure(CabinMount.Profile profile,ShellVolume next) {
        dz=profile.dzMount()!=null;
        mount.set(dz ? profile.dzMount() : next.fieldToBlock);
        if(volume!=next) {
            if(shellTexture!=0) org.lwjgl.opengl.GL11.glDeleteTextures(shellTexture);
            shellTexture=0;
            volume=next;
            clearances.clear();
            field.configure(next);
        }
    }
    final Matrix4f mount = new Matrix4f();
    private final Matrix4f toStorage = new Matrix4f(), fromStorage = new Matrix4f();

    Cabin(BlockEntity anchor) { this.anchor = anchor; }

    // The fitted shell and installed lamps share this frame even when the whole plot moves.
    private void updateStorageTransform() {
        var block = (SkinnableBlockEntity)anchor;
        var r = SkinnableBlockEntity.getRotations(block.getBlockState());
        rotation.rotationXYZ((float)Math.toRadians(r.x()),(float)Math.toRadians(r.y()),(float)Math.toRadians(r.z()));
        toStorage.rotation(rotation).mul(mount);
        toStorage.invert(fromStorage);
    }

    private static final AABB LAMP_BOUNDS = new AABB(-2.7, -.9, -7.6, 2.7, 4, 7.6);

    AABB blockLampBounds() {
        updateStorageTransform();
        var min = new Vector3f();
        var max = new Vector3f();
        toStorage.transformAab((float)LAMP_BOUNDS.minX, (float)LAMP_BOUNDS.minY, (float)LAMP_BOUNDS.minZ,
                (float)LAMP_BOUNDS.maxX, (float)LAMP_BOUNDS.maxY, (float)LAMP_BOUNDS.maxZ, min, max);
        return new AABB(min.x, min.y, min.z, max.x, max.y, max.z).move(Vec3.atCenterOf(anchor.getBlockPos()));
    }

    void locate(Vec3 camera, float partial) {
        updateStorageTransform();
        Vec3 origin = Vec3.atCenterOf(anchor.getBlockPos());
        var offset = toStorage.getTranslation(new Vector3f());
        Vec3 localCentre = origin.add(offset.x,offset.y,offset.z);
        Vec3 centre = body.point(localCentre,partial);
        var matrix = cabinToWorld.identity();
        for (int i=0;i<3;i++) {
            var axis = toStorage.transformDirection(new Vector3f(i==0?1:0,i==1?1:0,i==2?1:0));
            var v = body.point(localCentre.add(axis.x,axis.y,axis.z),partial).subtract(centre);
            matrix.setColumn(i,new org.joml.Vector4f((float)v.x,(float)v.y,(float)v.z,0));
        }
        var relative = centre.subtract(camera);
        distance = relative.lengthSqr();
        if (lastCamera != null) {
            var shift = camera.subtract(lastCamera);
            previous.set(worldToCabin).translate((float)shift.x,(float)shift.y,(float)shift.z);
        }
        matrix.setTranslation((float)relative.x,(float)relative.y,(float)relative.z);
        // Include the DZ38 window projection volume and the complete baked field.
        matrix.transformAab(-8,-3,-10,8,5,10,lightingMin,lightingMax);
        lightingMin.sub(.2f,.2f,.2f);
        lightingMax.add(.2f,.2f,.2f);
        matrix.invert(worldToCabin);
        if(volume!=null) worldToGrid.set(volume.blockToGrid).mul(mount).mul(worldToCabin);
        moving = previous.m33()!=0 && !previous.equals(worldToCabin,.0005f);
        lastCamera = camera;
        lights.clear();
    }

    boolean nearHull(Vec3 position) {
        var p = fromStorage.transformPosition(position.subtract(Vec3.atCenterOf(anchor.getBlockPos())).toVector3f());
        return LAMP_BOUNDS.contains(p.x,p.y,p.z);
    }

    boolean add(Vec3 position, int rgb, float intensity, float radius, Vec3 direction) {
        var v = fromStorage.transformPosition(position.subtract(Vec3.atCenterOf(anchor.getBlockPos())).toVector3f());
        if (Math.abs(v.x)>1.8 || Math.abs(v.z)>6.8 || v.y<-.6 || v.y>3.2) return false;
        // The atlas fades over its outer probe. Keep the complete illumination sphere there
        // only if even its receiver-normal offset stays clear of the fade.
        var scale=volume==null ? new Vector3f(1) : volume.fieldScale;
        if ((5-Math.abs(v.x)-.5)*scale.x < radius+.14 ||
                (Math.min(v.y+2,5-v.y)-.5)*scale.y < radius+.14 ||
                (10-Math.abs(v.z)-.5)*scale.z < radius+.14) return false;
        // A coarse probe on the opposite side of a plate can still contribute
        // through trilinear interpolation. Use the field only when the lamp and
        // its entire interpolation footprint fit inside proven transparent space.
        if (volume!=null && !volume.coversProbeFootprint(new Vec3(v),radius,clearance(position))) return false;
        // Quantise in vehicle space to avoid rebuilding transport on insignificant panel adjustment noise.
        var p = new Vec3(Math.rint(v.x*128)/128,Math.rint(v.y*128)/128,Math.rint(v.z*128)/128);
        var axis = direction == null ? Vec3.ZERO : new Vec3(fromStorage.transformDirection(direction.toVector3f()).normalize());
        lights.merge(new CabinField.Source(p,radius,axis),new CabinField.Light(rgb,Math.round(255*intensity)),CabinField.Light::plus);
        return true;
    }

    byte[] fieldPixels() { return field.update(lights); }

    boolean touchesShell(Vec3 relative,float radius) {
        if (volume==null) return false;
        var p=worldToGrid.transformPosition(relative.toVector3f());
        // Row lengths convert world-space sphere radius to each grid coordinate.
        for (int axis=0;axis<3;axis++) {
            float extent=radius*Vector3f.length(worldToGrid.get(0,axis),worldToGrid.get(1,axis),worldToGrid.get(2,axis));
            if (p.get(axis)<-extent || p.get(axis)>1+extent) return false;
        }
        return true;
    }

    void selectWorldLights(WorldBlockLights lights) {
        if (volume==null) return;
        var low=new Vector3f();
        var high=new Vector3f();
        worldToGrid.invertAffine(new Matrix4f()).transformAab(0,0,0,1,1,1,low,high);
        lights.include(low,high);
    }

    LampClearance clearance(Vec3 position) {
        if (volume==null) return LampClearance.NONE;
        var local=fromStorage.transformPosition(position.subtract(Vec3.atCenterOf(anchor.getBlockPos())).toVector3f());
        if (!LAMP_BOUNDS.contains(local.x,local.y,local.z)) return LampClearance.NONE;
        var seed=volume.clearanceSeed(new Vec3(local));
        return clearances.computeIfAbsent(seed,volume::clearance);
    }

    void updateModelDoors(boolean enabled,LocalLights.Transform owner) {
        if(volume!=null && !volume.modelLamps.isEmpty())
            field.updateDoors(enabled ? DoorOcclusion.INSTANCE.fieldPoses(cabinToWorld,lightingMin,lightingMax,owner) : java.util.List.of(),
                    StainedGlass.INSTANCE.fieldParts(cabinToWorld,lightingMin,lightingMax,owner));
    }

    void uploadShell() {
        if(volume!=null && shellTexture==0) shellTexture=volume.upload();
        if (TRACE && System.nanoTime()-lastTrace>500_000_000L) {
            lastTrace = System.nanoTime();
            System.out.println("[omiya.light] anchor="+anchor.getBlockPos()+" relative="+worldToCabin.getTranslation(new Vector3f())+" mounted="+lights);
        }
    }
    public void close() { if(shellTexture!=0) org.lwjgl.opengl.GL11.glDeleteTextures(shellTexture); }
}
