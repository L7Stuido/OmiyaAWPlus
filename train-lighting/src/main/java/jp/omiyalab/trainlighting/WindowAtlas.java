package jp.omiyalab.trainlighting;

import jp.omiyalab.trainlighting.vehicle.PlacedDoors;
import jp.omiyalab.trainlighting.vehicle.VehicleDoorModel;
import jp.omiyalab.trainlighting.vehicle.WindowBake;
import moe.plushie.armourers_workshop.core.blockentity.SkinnableBlockEntity;
import moe.plushie.armourers_workshop.core.math.OpenVector3f;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.system.MemoryUtil;

import java.util.*;
import java.util.concurrent.*;
import static jp.omiyalab.trainlighting.vehicle.WindowBake.*;
import static org.lwjgl.opengl.GL11.*;
import static org.lwjgl.opengl.GL12.*;
import static org.lwjgl.opengl.GL30.GL_R8;

/** Only the render thread owns slots. A worker shares closed projections across reimports. */
final class WindowAtlas {
    private static final int SLOTS=8;
    private static final ExecutorService worker=Executors.newSingleThreadExecutor(r ->
            Thread.ofPlatform().daemon().name("AW window bake").unstarted(r));
    private record Layout(OpenVector3f rotation,Vec3 origin,double extent,List<Vec3> lamps) {}
    private record Volume(String digest,byte[] data) {}
    private final Map<VehicleDoorModel,Map<Layout,CompletableFuture<Volume>>> requests=new WeakHashMap<>();
    private final LinkedHashMap<String,Volume> volumes=new LinkedHashMap<>(16,.75f,true);
    private final String[] keys=new String[SLOTS];
    private final long[] used=new long[SLOTS];
    private int texture;
    private long frame;

    void beginFrame() { frame++; }

    private Volume bake(VehicleDoorModel model,Layout layout) {
        long start=System.nanoTime();
        var bake=new WindowBake(model,layout.rotation,layout.origin,layout.extent,layout.lamps);
        if (!bake.usable()) return null;
        var id=bake.digest();
        var cached=volumes.get(id);
        if (cached==null) {
            cached=new Volume(id,bake.volume());
            if (volumes.size()>=16) volumes.pollFirstEntry();
            volumes.put(id,cached);
        }
        if (Boolean.getBoolean("omiya.lightTrace"))
            com.mojang.logging.LogUtils.getLogger().info("[aw.windows] {} lamps={} origin={} extent={} ms={}",
                    id,layout.lamps.size(),layout.origin,layout.extent,(System.nanoTime()-start)/1e6);
        return cached;
    }

    CompletableFuture<Volume> request(PlacedDoors car,Vec3 center,double extent,List<Vec3> lights) {
        var rotation=SkinnableBlockEntity.getRotations(car.owner.getBlockState());
        var origin=Vec3.atCenterOf(car.owner.getBlockPos()).subtract(center);
        var points=lights.stream().map(p -> p.subtract(center))
                .sorted(Comparator.comparingDouble(Vec3::z).thenComparingDouble(Vec3::x).thenComparingDouble(Vec3::y)).toList();
        var layout=new Layout(rotation,origin,extent,points);
        var layouts=requests.computeIfAbsent(car.model,m -> new LinkedHashMap<>(4,.75f,true));
        var previous=layouts.get(layout);
        if (previous!=null) return previous;
        if (layouts.size()>=4) layouts.remove(layouts.keySet().iterator().next());
        var model=car.model;
        var result=CompletableFuture.supplyAsync(() -> bake(model,layout),worker).exceptionally(ex -> {
            com.mojang.logging.LogUtils.getLogger().warn("Using analytic window light",ex);
            return null;
        });
        layouts.put(layout,result);
        return result;
    }

    int slot(CompletableFuture<?> request) {
        var volume=(Volume)request.getNow(null);
        if (volume==null) return -1;
        int slot=0;
        for (int i=0;i<SLOTS;i++) {
            if (volume.digest.equals(keys[i])) {
                used[i]=frame;
                return i;
            }
            if (used[i]<used[slot]) slot=i;
        }
        if (used[slot]==frame) return -1;
        texture();
        int saved=glGetInteger(GL_TEXTURE_BINDING_3D);
        var pixels=MemoryUtil.memAlloc(volume.data.length);
        try (var ignored=new LightTextureUpload()) {
            glBindTexture(GL_TEXTURE_3D,texture);
            glTexSubImage3D(GL_TEXTURE_3D,0,0,0,slot*HEIGHT*2,LENGTH,WIDTH,HEIGHT*2,
                    GL_RED,GL_UNSIGNED_BYTE,pixels.put(volume.data).flip());
        } finally {
            glBindTexture(GL_TEXTURE_3D,saved);
            MemoryUtil.memFree(pixels);
        }
        used[slot]=frame;
        keys[slot]=volume.digest;
        return slot;
    }

    int texture() {
        if (texture!=0) return texture;
        int saved=glGetInteger(GL_TEXTURE_BINDING_3D);
        try (var ignored=new LightTextureUpload()) {
            texture=glGenTextures();
            glBindTexture(GL_TEXTURE_3D,texture);
            glTexParameteri(GL_TEXTURE_3D,GL_TEXTURE_MIN_FILTER,GL_LINEAR);
            glTexParameteri(GL_TEXTURE_3D,GL_TEXTURE_MAG_FILTER,GL_LINEAR);
            glTexImage3D(GL_TEXTURE_3D,0,GL_R8,LENGTH,WIDTH,HEIGHT*2*SLOTS,0,GL_RED,GL_UNSIGNED_BYTE,0L);
        } finally { glBindTexture(GL_TEXTURE_3D,saved); }
        return texture;
    }

    void close() {
        if (texture!=0) glDeleteTextures(texture);
        texture=0;
        Arrays.fill(keys,null);
        Arrays.fill(used,0);
        requests.clear();
        worker.execute(volumes::clear);
    }
}
