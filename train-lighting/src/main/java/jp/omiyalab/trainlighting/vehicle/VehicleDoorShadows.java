package jp.omiyalab.trainlighting.vehicle;

import jp.omiyalab.omiyadoors.client.lighting.DoorLighting;
import jp.omiyalab.omiyadoors.client.lighting.DoorLighting.*;
import moe.plushie.armourers_workshop.core.blockentity.SkinnableBlockEntity;
import moe.plushie.armourers_workshop.core.math.OpenPoseStack;
import moe.plushie.armourers_workshop.core.math.OpenVector3f;
import moe.plushie.armourers_workshop.core.skin.texture.SkinPaintTypes;
import moe.plushie.armourers_workshop.core.skin.texture.SkinTextureData;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.level.LevelEvent;
import org.joml.Matrix4d;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import javax.imageio.ImageIO;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.*;
import java.util.concurrent.CompletableFuture;

/** Submit AW's bound, animated parts to the same shadow tables as standalone Doors. */
@EventBusSubscriber(modid="omiya_train_lighting", value=Dist.CLIENT)
public final class VehicleDoorShadows {
    record Alpha(int width, int height, byte[] pixels, String hash) {}
    private static final Map<Level, Map<BlockPos, Entry>> worlds = new IdentityHashMap<>();
    private static final Map<VehicleDoorModel, CompletableFuture<List<Mesh>>> meshes = new WeakHashMap<>();
    private static long generation;

    private static final class Entry {
        PlacedDoors vehicle;
        Instance id;
        DoorLighting.Backend backend;
        OpenVector3f rotation;
        double[] progress;
        boolean[] closing;
        long lastRevision = -1;
        final java.nio.FloatBuffer transform = java.nio.FloatBuffer.allocate(16);
        final Matrix4f node = new Matrix4f();
        final Matrix4d root = new Matrix4d();
        void release() {
            if (id != null) backend.release(id);
            id = null;
        }
    }

    public static void loaded(PlacedDoors vehicle) {
        var client = Minecraft.getInstance();
        var owner = vehicle.owner;
        var level = owner.getLevel();
        // Section compilation can resolve a door on a worker. Always enqueue, even during a
        // client pick or shadow pass: both iterate the indexes that registration updates.
        client.tell(() -> {
            if (level == null || level != client.level || owner.getLevel() != level || owner.isRemoved()) return;
            var pos = owner.getBlockPos();
            if (level.getBlockEntity(pos) != owner || !(owner instanceof PlacedDoors.Holder holder)
                    || holder.omiya$doors() != vehicle) return;
            register(level, pos, vehicle);
        });
    }

    private static void register(Level level, BlockPos pos, PlacedDoors vehicle) {
        var entry = worlds.computeIfAbsent(level, k -> new HashMap<>())
                .computeIfAbsent(pos, k -> new Entry());
        if (entry.vehicle == vehicle) return;
        if (entry.vehicle!=null) VehicleDoorTargets.remove(entry.vehicle);
        VehicleDoorTargets.add(vehicle);
        if (entry.vehicle != null && entry.vehicle.model != vehicle.model) entry.release();
        entry.lastRevision = -1;
        entry.vehicle = vehicle;
    }

    @SubscribeEvent
    public static void unload(LevelEvent.Unload event) {
        if (!event.getLevel().isClientSide()) return;
        var removed = worlds.remove(event.getLevel());
        if (removed != null) removed.values().forEach(entry -> { VehicleDoorTargets.remove(entry.vehicle); entry.release(); });
    }

    @SubscribeEvent
    public static void unloadChunk(net.neoforged.neoforge.event.level.ChunkEvent.Unload event) {
        if (!event.getLevel().isClientSide()) return;
        var entries = worlds.get(event.getLevel());
        if (entries == null) return;
        var chunk = event.getChunk().getPos();
        entries.entrySet().removeIf(pair -> {
            var pos = pair.getKey();
            if ((pos.getX() >> 4) != chunk.x || (pos.getZ() >> 4) != chunk.z) return false;
            VehicleDoorTargets.remove(pair.getValue().vehicle);
            pair.getValue().release();
            return true;
        });
    }

    static List<Mesh> bake(VehicleDoorModel model) {
        var result = new ArrayList<Mesh>();
        var images = new IdentityHashMap<SkinTextureData,Alpha>();
        var materials = new HashMap<String,Material>();
        for (var target : model.opticalParts()) {
            var faces = new ArrayList<Face>();
            for (var geom : target.chain().getLast().part().geometries()) for (var face : geom.faces()) {
                if (!face.isVisible()) continue;
                var tex = face.texturePos();
                var pose = new OpenPoseStack();
                face.transform().apply(pose);
                Vertex first = null, previous = null;
                for (var vertex : face.vertices()) {
                    if (vertex.color().paintType() == SkinPaintTypes.NONE) continue;
                    var p = vertex.position().transforming(pose.last().pose());
                    var uv = vertex.textureCoords();
                    var next = new Vertex(p.x(), p.y(), p.z(), uv.x()/tex.totalWidth(), uv.y()/tex.totalHeight());
                    if (previous != null) {
                        var alpha = images.computeIfAbsent(tex.data(), VehicleDoorShadows::alpha);
                        int opacity = vertex.color().alpha();
                        String key = alpha.hash() + "_" + opacity;
                        var mat = materials.computeIfAbsent(key, k -> material(k, alpha, opacity));
                        faces.add(new Face(mat, first, previous, next, next, 0, 0, 0));
                    }
                    if (first == null) first = next; else previous = next;
                }
            }
            result.add(new Mesh(faces));
        }
        return List.copyOf(result);
    }

    static Alpha alpha(SkinTextureData texture) {
        if (texture != null && texture.bytes().length != 0) {
            try (var in = new ByteArrayInputStream(texture.bytes())) {
                var image = ImageIO.read(in);
                if (image != null && image.getColorModel().hasAlpha()) {
                    byte[] pixels = new byte[image.getWidth() * image.getHeight()];
                    boolean partial = false;
                    for (int y=0, i=0; y<image.getHeight(); y++) for (int x=0; x<image.getWidth(); x++, i++) {
                        pixels[i] = (byte)(image.getRGB(x,y) >>> 24);
                        partial |= pixels[i] != (byte)255;
                    }
                    if (partial) return new Alpha(image.getWidth(), image.getHeight(), pixels,
                            jp.omiyalab.omiyadoors.animation.ContentHash.of(texture.bytes()));
                }
            } catch (IOException ignored) { }
        }
        return new Alpha(1, 1, null, "solid");
    }

    private static Material material(String key, Alpha alpha, int opacity) {
        ByteBuffer data = null;
        if (alpha.pixels() != null || opacity < 255) {
            data = ByteBuffer.allocate(alpha.width() * alpha.height());
            for (int i=0; i<data.capacity(); i++) {
                int pixel = alpha.pixels() == null ? 255 : alpha.pixels()[i] & 255;
                data.put(i, (byte)((pixel * opacity + 127) / 255));
            }
        }
        return new Material(ResourceLocation.fromNamespaceAndPath("omiya_train_lighting","aw/" + key),
                null, null, data == null ? AlphaMode.OPAQUE : AlphaMode.TRANSLUCENT,
                alpha.width(), alpha.height(), data, false, true);
    }

    public static void prepare(Level level, float partial, DoorLighting.Backend backend) {
        var entries = worlds.get(level);
        if (entries == null) return;
        entries.values().removeIf(entry -> {
            var vehicle = entry.vehicle;
            var owner = vehicle.owner;
            if (owner.isRemoved() || !(owner instanceof PlacedDoors.Holder holder) || holder.omiya$doors() != vehicle) {
                entry.release();
                VehicleDoorTargets.remove(vehicle);
                // A replacement resolved above will register after this iteration.
                return true;
            }
            if (vehicle.model.doors.isEmpty()) return false;
            var future = meshes.computeIfAbsent(vehicle.model, model -> CompletableFuture
                    .supplyAsync(() -> bake(model), Util.backgroundExecutor()).exceptionally(ex -> {
                        com.mojang.logging.LogUtils.getLogger().warn("Could not build vehicle door shadow meshes",ex);
                        return List.of();
                    }));
            var parts = future.getNow(null);
            if (parts == null || parts.isEmpty()) return false;
            var pos = owner.getBlockPos();
            var root = new Matrix4d().translation(pos.getX()+.5, pos.getY()+.5, pos.getZ()+.5);
            UUID body = ModList.get().isLoaded("sable") ? Mounted.pose(owner, partial, root) : null;
            boolean register = entry.id == null || entry.backend != backend || !Objects.equals(body, entry.id.body());
            if (register) {
                entry.release();
                entry.backend = backend;
                entry.id = new Instance(level.dimension().location(), body, pos, ++generation);
                backend.register(entry.id, parts);
                entry.progress = new double[parts.size()];
                entry.closing = new boolean[parts.size()];
            }
            if (register || !root.equals(entry.root)) backend.updateRoot(entry.id, entry.root.set(root));
            var rotation = SkinnableBlockEntity.getRotations(owner.getBlockState());
            boolean rotated = !rotation.equals(entry.rotation);
            entry.rotation = rotation;
            long revision = vehicle.state.poseRevision();
            if (backend instanceof jp.omiyalab.trainlighting.DoorOcclusion shadows) {
                shadows.reportSettled(entry.id,!vehicle.state.moving());
                // REV builds local lamp visibility from the whole set of door meshes.
                // Reuse the last stationary shadow during travel. The rendered mesh,
                // Sable pose, passenger collision and door controls remain live.
                if (vehicle.state.moving() && !register && !rotated) {
                    entry.lastRevision = -1;
                    return false;
                }
            }
            if (!vehicle.state.moving() && entry.lastRevision == revision && !register && !rotated) return false;
            entry.lastRevision = revision;
            double now = VehicleDoorSync.animationTick(level) + (double)partial;
            for (int i=0; i<parts.size(); i++) {
                var part = vehicle.model.opticalParts().get(i);
                double progress = vehicle.state.progress(part.door(), now);
                boolean closing = vehicle.state.closing(part.door());
                if (!register && !rotated && entry.progress[i] == progress && entry.closing[i] == closing) continue;
                var m = vehicle.model.transform(part, progress, closing, rotation).last().pose();
                m.store(entry.transform);
                backend.updateNode(entry.id, i, entry.node.set(entry.transform.array()));
                entry.progress[i] = progress;
                entry.closing[i] = closing;
            }
            return false;
        });
    }

    private static final class Mounted {
        static UUID pose(SkinnableBlockEntity owner, float partial, Matrix4d root) {
            if (!(dev.ryanhcode.sable.Sable.HELPER.getContaining(owner.getLevel(), owner.getBlockPos())
                    instanceof dev.ryanhcode.sable.sublevel.ClientSubLevel body)) return null;
            var pose = body.renderPose(partial);
            var center = pose.transformPosition(root.getTranslation(new Vector3d()));
            root.translation(center).rotate(pose.orientation()).scale(pose.scale());
            return body.getUniqueId();
        }
    }
}
