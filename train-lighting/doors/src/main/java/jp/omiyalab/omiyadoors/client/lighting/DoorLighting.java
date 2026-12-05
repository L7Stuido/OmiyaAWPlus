package jp.omiyalab.omiyadoors.client.lighting;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;

import org.joml.Matrix4dc;
import org.joml.Matrix4fc;

import java.util.List;
import java.util.UUID;

/**
 * Optional client API. Register on the render thread. Meshes are shared and immutable. Compose
 * worldFromDoor (double precision) with doorFromNode (block units) before camera subtraction. Quads
 * are ordered 012,023; a repeated fourth vertex denotes a single triangle.
 */
public final class DoorLighting {
    public enum AlphaMode {
        OPAQUE,
        CUTOUT,
        TRANSLUCENT
    }

    public record Material(
            ResourceLocation color,
            ResourceLocation normal,
            ResourceLocation specular,
            AlphaMode mode,
            int width,
            int height,
            java.nio.ByteBuffer alpha,
            boolean clamp,
            boolean doubleSided) {
        public Material(ResourceLocation color, ResourceLocation normal, ResourceLocation specular,
                        AlphaMode mode, int width, int height, java.nio.ByteBuffer alpha, boolean clamp) {
            this(color, normal, specular, mode, width, height, alpha, clamp, false);
        }

        public Material {
            if (alpha != null) alpha = alpha.asReadOnlyBuffer();
        }

        @Override
        public java.nio.ByteBuffer alpha() {
            return alpha == null ? null : alpha.asReadOnlyBuffer();
        }

        public int opacity(float u, float v) {
            if (alpha == null) return 255;
            int x = (int) Math.floor(u * width), y = (int) Math.floor(v * height);
            x = clamp ? Math.clamp(x, 0, width - 1) : Math.floorMod(x, width);
            y = clamp ? Math.clamp(y, 0, height - 1) : Math.floorMod(y, height);
            return alpha.get(y * width + x) & 255;
        }
    }

    public record Vertex(float x, float y, float z, float u, float v) {}

    public record Face(
            Material material,
            Vertex a,
            Vertex b,
            Vertex c,
            Vertex d,
            float nx,
            float ny,
            float nz) {}

    public record Mesh(List<Face> faces) {
        public Mesh {
            faces = List.copyOf(faces);
        }
    }

    public record Instance(
            ResourceLocation dimension, UUID body, BlockPos storage, long generation) {}

    public interface Backend {
        default boolean enabled() { return true; }

        void register(Instance id, List<Mesh> nodes);

        void updateRoot(Instance id, Matrix4dc worldFromDoor);

        void updateNode(Instance id, int index, Matrix4fc doorFromNode);

        void release(Instance id);

        /** Return the actual intersecting light count, or -1 if unavailable. */
        default int lightCount(Instance id) {
            return -1;
        }
    }

    private static Backend backend;

    private DoorLighting() {}

    public static void setBackend(Backend next) {
        if (backend == next) return;
        DoorLightingScene.releaseInstances();
        backend = next;
    }

    public static Backend backend() {
        return backend;
    }
}
