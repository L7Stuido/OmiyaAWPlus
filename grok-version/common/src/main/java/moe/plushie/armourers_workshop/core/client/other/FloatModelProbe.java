package moe.plushie.armourers_workshop.core.client.other;

import moe.plushie.armourers_workshop.api.client.IMeshData;
import moe.plushie.armourers_workshop.api.client.IGraphicsElement;
import moe.plushie.armourers_workshop.api.client.IGraphicsRenderable;
import moe.plushie.armourers_workshop.api.client.IRenderAttachment;
import moe.plushie.armourers_workshop.api.client.IRenderType;
import moe.plushie.armourers_workshop.api.client.IVertexConsumer;
import moe.plushie.armourers_workshop.api.core.math.IPoseStack;
import moe.plushie.armourers_workshop.core.client.bake.BakedSkinPart;
import moe.plushie.armourers_workshop.core.client.bake.BakedSkin;
import moe.plushie.armourers_workshop.core.client.texture.SmartTexture;
import moe.plushie.armourers_workshop.core.math.OpenMatrix4f;
import moe.plushie.armourers_workshop.core.math.OpenPoseStack;
import moe.plushie.armourers_workshop.core.skin.texture.SkinPaintScheme;
import moe.plushie.armourers_workshop.init.ModLog;
import net.minecraft.core.BlockPos;
import net.minecraft.client.Minecraft;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL30;
import org.lwjgl.system.MemoryStack;

import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashSet;

/** Bounded CPU/GPU diagnostics for placed imported geometry below ADVANCED_FLOAT. */
public final class FloatModelProbe {
    private static final boolean ENABLED = Boolean.getBoolean("aw.floatProbe");
    private static final String BLOCK_FILTER = System.getProperty("aw.floatProbe.block", "");
    private static final String PART_FILTER = System.getProperty("aw.floatProbe.part", "");
    private static final String SKIN_FILTER = System.getProperty("aw.floatProbe.skin", "");
    private static final int VERTICES = 12;
    private static final int MAX_SAMPLES = 120;
    private static final HashSet<Integer> DUMPED_PROGRAMS = new HashSet<>();
    private static final HashSet<Integer> LISTED_PARTS = new HashSet<>();
    private static BlockPos currentBlock;
    private static IPoseStack.Pose currentBlockPose;
    private static String selectedBlock;
    private static Integer selectedPart;
    private static long lastSampleNs;
    private static int samples;
    private static Sample active;
    private static Sample cpuBatch;

    static {
        if (ENABLED) {
            ModLog.info("[aw.floatProbe] enabled: placed FLOAT custom geometry, cached VBO, at most 12 vertices/second and 120 samples; blockFilter={} partFilter={}", BLOCK_FILTER, PART_FILTER);
        }
    }

    private FloatModelProbe() { }

    public static BlockScope enterBlock(BlockPos pos, IPoseStack.Pose pose) {
        var previous = ENABLED ? new BlockScope(currentBlock, currentBlockPose) : null;
        if (ENABLED) {
            currentBlock = pos;
            currentBlockPose = pose;
        }
        return previous;
    }

    public static void leaveBlock(BlockScope previous) {
        if (previous != null) {
            currentBlock = previous.block;
            currentBlockPose = previous.pose;
        }
    }

    // Rendering policy is independent of diagnostics. Only the custom FLOAT
    // cached path calls this probe, and filters affect sampling alone.
    public static boolean shouldCapture() {
        return ENABLED && currentBlock != null;
    }

    public static void inventory(BakedSkinPart part, BakedSkin skin, ConcurrentBufferCompiler.Group group) {
        if (!shouldCapture() || LISTED_PARTS.size() >= 64 || !LISTED_PARTS.add(part.id())) {
            return;
        }
        int count = 0;
        for (var pass : group.passes()) {
            count += pass.vertexCount;
        }
        ModLog.info("[aw.floatProbe.target] block={} part={} name={} skin={} identifier={} vertices={}",
                currentBlock, part.id(), part.name(), skin.skin().customName(), skin.identifier(), count);
    }

    public static Sample capture(BakedSkinPart part, BakedSkin skin, SkinPaintScheme scheme,
                                 ConcurrentBufferCompiler.Pass pass, IPoseStack.Pose pose,
                                 int light, int overlay) {
        if (!shouldCapture() || samples >= MAX_SAMPLES || pass.isOutline()
                || pass.vertexCount == 0 || pass.localBytes == null || pass.format.byteSize() != 36) {
            return null;
        }
        String block = currentBlock.getX() + "," + currentBlock.getY() + "," + currentBlock.getZ();
        if ((!BLOCK_FILTER.isEmpty() && !BLOCK_FILTER.equals(block))
                || (!PART_FILTER.isEmpty() && !PART_FILTER.equals(part.name()))
                || (!SKIN_FILTER.isEmpty() && !SKIN_FILTER.equals(skin.skin().customName()) && !SKIN_FILTER.equals(skin.identifier()))
                || (selectedBlock != null && !selectedBlock.equals(block))
                || (selectedPart != null && selectedPart != part.id())) {
            return null;
        }
        long now = System.nanoTime();
        if (now - lastSampleNs < 1_000_000_000L) {
            return null;
        }
        lastSampleNs = now;
        selectedBlock = block;
        selectedPart = part.id();
        var saved = new OpenPoseStack.Pose(pose);
        var blockPose = new OpenPoseStack.Pose(currentBlockPose);
        var camera = Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
        var reference = new Positions();
        var localReference = new Positions();
        var referenceStack = new OpenPoseStack();
        var localStack = new OpenPoseStack();
        int[] visitedFaces = {0};
        part.quads().forEach((type, quads) -> {
            if (type != pass.renderType()) {
                return;
            }
            quads.forEach((transform, faces) -> {
                if (reference.full() || visitedFaces[0] >= 128) {
                    return;
                }
                referenceStack.last().set(saved);
                localStack.setIdentity();
                transform.apply(referenceStack);
                transform.apply(localStack);
                for (var face : faces) {
                    if (reference.full() || visitedFaces[0]++ >= 128) {
                        break;
                    }
                    face.render(part, scheme, light, overlay, referenceStack, reference);
                    face.render(part, scheme, light, overlay, localStack, localReference);
                }
            });
        });
        // duplicate() resets byte order. Explicit native order is essential for
        // reading the Minecraft float vertex layout; this buffer is never drawn.
        var bytes = pass.localBytes.duplicate().order(ByteOrder.nativeOrder());
        int count = Math.min(Math.min(reference.count, localReference.count), Math.min(VERTICES, pass.vertexCount));
        if (count == 0) {
            return null;
        }
        var local = new float[count][4];
        var transformed = new float[count][4];
        float localError = 0;
        float positionError = 0;
        for (int i = 0; i < count; ++i) {
            int offset = i * pass.format.byteSize();
            local[i] = new float[]{bytes.getFloat(offset), bytes.getFloat(offset + 4), bytes.getFloat(offset + 8), 1};
            transformed[i] = multiply(saved.pose(), local[i]);
            localError = Math.max(localError, xyzError(localReference.values[i], local[i]));
            positionError = Math.max(positionError, xyzError(reference.values[i], transformed[i]));
        }
        var sample = new Sample(++samples, pass.data(), local, reference, count);
        ModLog.info("[aw.floatProbe] sample={} block={} part={} name={} type={} material={} vertices={} stride={} mode={} localError={} positionError={} pose={}",
                sample.id, block, part.id(), part.name(), part.type().name(), pass.renderType().name(),
                pass.vertexCount, pass.format.byteSize(), pass.format.mode(), localError, positionError, RenderTrace.poseState(saved));
        ModLog.info("[aw.floatProbe.skin] sample={} skin={} identifier={}", sample.id, skin.skin().customName(), skin.identifier());
        ModLog.info("[aw.floatProbe.anchor] sample={} camera=[{}, {}, {}] expectedBlockCenter=[{}, {}, {}] blockPose={} partMinusBlock=[{}, {}, {}]",
                sample.id, camera.x, camera.y, camera.z,
                currentBlock.getX() + 0.5 - camera.x, currentBlock.getY() + 0.5 - camera.y, currentBlock.getZ() + 0.5 - camera.z,
                RenderTrace.poseState(blockPose), saved.pose().m30 - blockPose.pose().m30,
                saved.pose().m31 - blockPose.pose().m31, saved.pose().m32 - blockPose.pose().m32);
        for (int i = 0; i < count; ++i) {
            ModLog.info("[aw.floatProbe.vertex] sample={} i={} local={} cpu={} cachedCTM={}", sample.id, i,
                    Arrays.toString(local[i]), Arrays.toString(reference.values[i]), Arrays.toString(transformed[i]));
        }
        return sample;
    }

    public static Sample activate(Sample sample) {
        var previous = active;
        active = sample;
        return previous;
    }

    public static IGraphicsElement reference(Sample sample, IRenderType type) {
        return new Reference(sample, type);
    }

    /** Read-only HEAD hook, after vanilla shader/default uniforms and mesh bind. */
    public static void beforeVanillaDraw(int mode, int count, int indexType, long indices) {
        var sample = cpuBatch;
        if (sample == null || sample.cpuDrawn) {
            return;
        }
        sample.cpuDrawn = true;
        try (var stack = MemoryStack.stackPush()) {
            int program = GL20.glGetInteger(GL20.GL_CURRENT_PROGRAM);
            var mv = matrix(program, "ModelViewMat", stack);
            var proj = matrix(program, "ProjMat", stack);
            var object = matrix(program, "aw_ModelViewMatrix", stack);
            int location = GL20.glGetUniformLocation(program, "aw_MatrixFlags");
            int flags = location < 0 ? 0 : GL20.glGetUniformi(program, location);
            ModLog.info("[aw.floatProbe.cpuDraw] sample={} program={} vao={} ebo={} mode={} indexCount={} indexType={} indices={} flags={} mv={} proj={} object={}",
                    sample.id, program, GL20.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING), GL20.glGetInteger(GL20.GL_ELEMENT_ARRAY_BUFFER_BINDING),
                    mode, count, indexType, indices, flags, Arrays.toString(mv), Arrays.toString(proj), Arrays.toString(object));
            logDepthState(sample.id, "cpu");
            if (mv != null && proj != null && ((flags & 1) == 0 || object != null)) {
                sample.cpuClip = new float[sample.count][];
                for (int i = 0; i < sample.count; ++i) {
                    var position = (flags & 1) == 0 ? sample.cpu[i] : multiply(object, sample.cpu[i]);
                    sample.cpuClip[i] = multiply(proj, multiply(mv, position));
                }
            }
            dumpVertexShader(program, stack);
        } catch (RuntimeException exception) {
            ModLog.warn("[aw.floatProbe] CPU draw capture failed: {}", exception.toString());
        }
    }

    /** Called after the actual cached mesh VAO is bound, immediately before draw. */
    public static void beforeDraw(IMeshData mesh) {
        var sample = active;
        if (sample == null || sample.mesh != mesh || sample.drawn) {
            return;
        }
        sample.drawn = true;
        try (var stack = MemoryStack.stackPush()) {
            int program = GL20.glGetInteger(GL20.GL_CURRENT_PROGRAM);
            var mv = matrix(program, "ModelViewMat", stack);
            var irisMv = matrix(program, "iris_ModelViewMat", stack);
            var proj = matrix(program, "ProjMat", stack);
            var object = matrix(program, "aw_ModelViewMatrix", stack);
            int flagsLocation = GL20.glGetUniformLocation(program, "aw_MatrixFlags");
            int flags = flagsLocation < 0 ? 0 : GL20.glGetUniformi(program, flagsLocation);
            int location = GL20.glGetAttribLocation(program, "Position");
            ModLog.info("[aw.floatProbe.draw] sample={} program={} vao={} ebo={} meshVbo={} meshOffset={} flags={} flagsLocation={} positionLocation={} mv={} irisMv={} proj={} object={}",
                    sample.id, program, GL20.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING),
                    GL20.glGetInteger(GL20.GL_ELEMENT_ARRAY_BUFFER_BINDING), mesh.gpuBufferId(), mesh.gpuByteOffset(),
                    flags, flagsLocation, location, Arrays.toString(mv), Arrays.toString(irisMv), Arrays.toString(proj), Arrays.toString(object));
            logDepthState(sample.id, "vbo");
            if (location >= 0) {
                ModLog.info("[aw.floatProbe.attribute] sample={} enabled={} size={} type={} normalized={} stride={} buffer={} pointer={}",
                        sample.id, GL20.glGetVertexAttribi(location, GL20.GL_VERTEX_ATTRIB_ARRAY_ENABLED),
                        GL20.glGetVertexAttribi(location, GL20.GL_VERTEX_ATTRIB_ARRAY_SIZE),
                        GL20.glGetVertexAttribi(location, GL20.GL_VERTEX_ATTRIB_ARRAY_TYPE),
                        GL20.glGetVertexAttribi(location, GL20.GL_VERTEX_ATTRIB_ARRAY_NORMALIZED),
                        GL20.glGetVertexAttribi(location, GL20.GL_VERTEX_ATTRIB_ARRAY_STRIDE),
                        GL20.glGetVertexAttribi(location, GL20.GL_VERTEX_ATTRIB_ARRAY_BUFFER_BINDING),
                        GL20.glGetVertexAttribPointer(location, GL20.GL_VERTEX_ATTRIB_ARRAY_POINTER));
                readVertexSample(sample, location, stack);
            }
            if (mv != null && proj != null && ((flags & 1) == 0 || object != null)) {
                for (int i = 0; i < sample.count; ++i) {
                    var gpuPosition = (flags & 1) == 0 ? sample.local[i] : multiply(object, sample.local[i]);
                    var gpuClip = multiply(proj, multiply(mv, gpuPosition));
                    var cpuClip = multiply(proj, multiply(mv, sample.cpu[i]));
                    ModLog.info("[aw.floatProbe.clip] sample={} i={} cpuUsingDrawMV={} vbo={} ndcError={}",
                            sample.id, i, Arrays.toString(cpuClip), Arrays.toString(gpuClip), ndcError(cpuClip, gpuClip));
                    if (sample.cpuClip != null) {
                        ModLog.info("[aw.floatProbe.pair] sample={} i={} actualCpuClip={} actualVboClip={} ndcError={}",
                                sample.id, i, Arrays.toString(sample.cpuClip[i]), Arrays.toString(gpuClip), ndcError(sample.cpuClip[i], gpuClip));
                    }
                }
            }
            dumpVertexShader(program, stack);
        } catch (RuntimeException exception) {
            ModLog.warn("[aw.floatProbe] draw capture failed: {}", exception.toString());
        }
    }

    private static void logDepthState(int sample, String path) {
        ModLog.info("[aw.floatProbe.depth] sample={} path={} enabled={} factor={} units={}", sample, path,
                GL11.glIsEnabled(GL11.GL_POLYGON_OFFSET_FILL), GL11.glGetFloat(GL11.GL_POLYGON_OFFSET_FACTOR),
                GL11.glGetFloat(GL11.GL_POLYGON_OFFSET_UNITS));
    }

    private static void readVertexSample(Sample sample, int location, MemoryStack stack) {
        int buffer = GL20.glGetVertexAttribi(location, GL20.GL_VERTEX_ATTRIB_ARRAY_BUFFER_BINDING);
        int stride = GL20.glGetVertexAttribi(location, GL20.GL_VERTEX_ATTRIB_ARRAY_STRIDE);
        long offset = GL20.glGetVertexAttribPointer(location, GL20.GL_VERTEX_ATTRIB_ARRAY_POINTER);
        if (buffer <= 0 || stride != 36 || GL20.glGetVertexAttribi(location, GL20.GL_VERTEX_ATTRIB_ARRAY_TYPE) != GL15.GL_FLOAT) {
            ModLog.info("[aw.floatProbe.gpuBytes] sample={} skipped: unexpected layout", sample.id);
            return;
        }
        int previous = GL20.glGetInteger(GL31.GL_COPY_READ_BUFFER);
        try {
            GL15.glBindBuffer(GL31.GL_COPY_READ_BUFFER, buffer);
            int length = sample.count * stride; // at most 432 bytes, once per second
            int size = GL15.glGetBufferParameteri(GL31.GL_COPY_READ_BUFFER, GL15.GL_BUFFER_SIZE);
            if (offset < 0 || offset + length > size) {
                ModLog.info("[aw.floatProbe.gpuBytes] sample={} skipped: offset={} bytes={} capacity={}", sample.id, offset, length, size);
                return;
            }
            var bytes = stack.malloc(length).order(ByteOrder.nativeOrder());
            GL15.glGetBufferSubData(GL31.GL_COPY_READ_BUFFER, offset, bytes);
            float error = 0;
            for (int i = 0; i < sample.count; ++i) {
                int base = i * stride;
                var actual = new float[]{bytes.getFloat(base), bytes.getFloat(base + 4), bytes.getFloat(base + 8), 1};
                error = Math.max(error, xyzError(sample.local[i], actual));
                ModLog.info("[aw.floatProbe.gpuVertex] sample={} i={} actual={} expected={}",
                        sample.id, i, Arrays.toString(actual), Arrays.toString(sample.local[i]));
            }
            ModLog.info("[aw.floatProbe.gpuBytes] sample={} bytes={} positionError={}", sample.id, length, error);
        } finally {
            GL15.glBindBuffer(GL31.GL_COPY_READ_BUFFER, previous);
        }
    }

    private static float[] matrix(int program, String name, MemoryStack stack) {
        int location = GL20.glGetUniformLocation(program, name);
        if (location < 0) {
            return null;
        }
        var buffer = stack.mallocFloat(16);
        GL20.glGetUniformfv(program, location, buffer);
        var values = new float[16];
        buffer.get(values);
        return values;
    }

    private static void dumpVertexShader(int program, MemoryStack stack) {
        if (DUMPED_PROGRAMS.size() >= 8 || !DUMPED_PROGRAMS.add(program)) {
            return;
        }
        int count = GL20.glGetProgrami(program, GL20.GL_ATTACHED_SHADERS);
        if (count <= 0) {
            return;
        }
        var shaders = stack.mallocInt(count);
        var written = stack.mallocInt(1);
        GL20.glGetAttachedShaders(program, written, shaders);
        for (int i = 0; i < written.get(0); ++i) {
            int shader = shaders.get(i);
            if (GL20.glGetShaderi(shader, GL20.GL_SHADER_TYPE) == GL20.GL_VERTEX_SHADER) {
                try {
                    var file = Path.of("logs", "aw-float-probe-" + program + "-" + shader + ".vert");
                    Files.createDirectories(file.getParent());
                    Files.writeString(file, GL20.glGetShaderSource(shader));
                    ModLog.info("[aw.floatProbe] shader={}", file.toAbsolutePath());
                } catch (java.io.IOException exception) {
                    ModLog.warn("[aw.floatProbe] shader dump failed: {}", exception.toString());
                }
            }
        }
    }

    // Unlike OpenMatrix4f.multiply(float[]), the diagnostic must retain output w.
    public static float[] multiply(OpenMatrix4f matrix, float[] value) {
        return multiply(new float[]{matrix.m00, matrix.m01, matrix.m02, matrix.m03,
                matrix.m10, matrix.m11, matrix.m12, matrix.m13,
                matrix.m20, matrix.m21, matrix.m22, matrix.m23,
                matrix.m30, matrix.m31, matrix.m32, matrix.m33}, value);
    }

    public static float[] multiply(float[] matrix, float[] value) {
        var result = new float[4];
        for (int row = 0; row < 4; ++row) {
            result[row] = Math.fma(matrix[row], value[0], Math.fma(matrix[4 + row], value[1],
                    Math.fma(matrix[8 + row], value[2], matrix[12 + row] * value[3])));
        }
        return result;
    }

    private static float xyzError(float[] left, float[] right) {
        return Math.max(Math.abs(left[0] - right[0]), Math.max(Math.abs(left[1] - right[1]), Math.abs(left[2] - right[2])));
    }

    private static float ndcError(float[] left, float[] right) {
        if (Math.abs(left[3]) < 1e-8f || Math.abs(right[3]) < 1e-8f) {
            return Float.NaN;
        }
        return xyzError(new float[]{left[0] / left[3], left[1] / left[3], left[2] / left[3]},
                new float[]{right[0] / right[3], right[1] / right[3], right[2] / right[3]});
    }

    public static final class Sample {
        private final int id;
        private final IMeshData mesh;
        private final float[][] local;
        private final float[][] cpu;
        private final Positions reference;
        private final int count;
        private boolean drawn;
        private boolean cpuDrawn;
        private float[][] cpuClip;

        private Sample(int id, IMeshData mesh, float[][] local, Positions reference, int count) {
            this.id = id;
            this.mesh = mesh;
            this.local = local;
            this.cpu = reference.values;
            this.reference = reference;
            this.count = count;
        }
    }

    public record BlockScope(BlockPos block, IPoseStack.Pose pose) { }

    // Twelve freshly captured face vertices use the same normal CPU upload path
    // as submitWithoutVBO. No compiled byte replay and no GPU buffer readback.
    private static final class Reference implements IGraphicsElement, IGraphicsRenderable {
        private final Sample sample;
        private final IRenderType type;

        private Reference(Sample sample, IRenderType type) {
            this.sample = sample;
            this.type = type;
        }

        public IRenderType renderType() { return type; }

        public void render(IPoseStack.Pose pose, IVertexConsumer builder) {
            if (!(builder instanceof SceneBufferBuilder scene)) {
                return;
            }
            var texture = SmartTexture.of(type);
            if (texture != null) {
                texture.retain();
            }
            scene.addAttachment(new IRenderAttachment() {
                private Sample previous;
                public void setupRenderState() {
                    previous = cpuBatch;
                    cpuBatch = sample;
                }
                public void clearRenderState() {
                    cpuBatch = previous;
                    if (texture != null) {
                        texture.release();
                    }
                }
            });
            for (int i = 0; i < sample.count; ++i) {
                var value = sample.cpu[i];
                var data = sample.reference;
                builder.vertex(value[0], value[1], value[2])
                        .color(data.colors[i][0], data.colors[i][1], data.colors[i][2], data.colors[i][3])
                        .uv(data.uvs[i][0], data.uvs[i][1])
                        .overlayCoords(data.overlays[i][0], data.overlays[i][1])
                        .uv2(data.lights[i][0], data.lights[i][1])
                        .normal(data.normals[i][0], data.normals[i][1], data.normals[i][2])
                        .endVertex();
            }
        }
    }

    private static final class Positions implements IVertexConsumer {
        private final float[][] values = new float[VERTICES][4];
        private final int[][] colors = new int[VERTICES][4];
        private final float[][] uvs = new float[VERTICES][2];
        private final int[][] overlays = new int[VERTICES][2];
        private final int[][] lights = new int[VERTICES][2];
        private final float[][] normals = new float[VERTICES][3];
        private int count;
        private int current = -1;

        private boolean full() { return count == VERTICES; }
        public IVertexConsumer vertex(float x, float y, float z) {
            current = -1;
            if (!full()) {
                current = count;
                values[count++] = new float[]{x, y, z, 1};
            }
            return this;
        }
        public IVertexConsumer color(int r, int g, int b, int a) {
            if (current >= 0) { colors[current] = new int[]{r, g, b, a}; }
            return this;
        }
        public IVertexConsumer uv(float u, float v) {
            if (current >= 0) { uvs[current] = new float[]{u, v}; }
            return this;
        }
        public IVertexConsumer overlayCoords(int u, int v) {
            if (current >= 0) { overlays[current] = new int[]{u, v}; }
            return this;
        }
        public IVertexConsumer uv2(int u, int v) {
            if (current >= 0) { lights[current] = new int[]{u, v}; }
            return this;
        }
        public IVertexConsumer normal(float x, float y, float z) {
            if (current >= 0) { normals[current] = new float[]{x, y, z}; }
            return this;
        }
        public void endVertex() { }
    }
}
