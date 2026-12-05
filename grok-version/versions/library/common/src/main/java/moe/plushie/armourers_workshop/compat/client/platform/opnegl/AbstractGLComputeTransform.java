package moe.plushie.armourers_workshop.compat.client.platform.opnegl;

import moe.plushie.armourers_workshop.api.annotation.Dist;
import moe.plushie.armourers_workshop.api.annotation.OnlyIn;
import moe.plushie.armourers_workshop.api.client.IMeshData;
import moe.plushie.armourers_workshop.core.math.OpenPoseStack;
import moe.plushie.armourers_workshop.core.utils.MatrixUtils;
import moe.plushie.armourers_workshop.init.ModLog;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;

@OnlyIn(Dist.CLIENT)
public final class AbstractGLComputeTransform {

    private static final int RING = 8;
    private static final int STRIDE = 36;

    private static final String SOURCE = """
            #version 430
            layout(local_size_x = 64) in;
            layout(std430, binding = 0) readonly buffer Src { uint src[]; };
            layout(std430, binding = 1) writeonly buffer Dst { uint dst[]; };
            uniform mat4 uTransform;
            uniform mat3 uNormal;
            uniform uint uCount;
            void main() {
                uint i = gl_GlobalInvocationID.x;
                if (i >= uCount) {
                    return;
                }
                uint b = i * 9u;
                vec3 pos = vec3(uintBitsToFloat(src[b]), uintBitsToFloat(src[b + 1u]), uintBitsToFloat(src[b + 2u]));
                vec4 p = uTransform * vec4(pos, 1.0);
                dst[b] = floatBitsToUint(p.x);
                dst[b + 1u] = floatBitsToUint(p.y);
                dst[b + 2u] = floatBitsToUint(p.z);
                dst[b + 3u] = src[b + 3u];
                dst[b + 4u] = src[b + 4u];
                dst[b + 5u] = src[b + 5u];
                dst[b + 6u] = src[b + 6u];
                dst[b + 7u] = src[b + 7u];
                uint packed = src[b + 8u];
                vec3 n = vec3(float(int(packed << 24) >> 24), float(int(packed << 16) >> 24), float(int(packed << 8) >> 24)) / 127.0;
                n = normalize(uNormal * n);
                ivec3 ni = ivec3(round(clamp(n, -1.0, 1.0) * 127.0));
                dst[b + 8u] = uint(ni.x & 255) | uint((ni.y & 255) << 8) | uint((ni.z & 255) << 16);
            }
            """;

    private static final AbstractGLIndexBuffer INDEXER = new AbstractGLIndexBuffer(4, 6, (builder, index) -> {
        builder.accept(index);
        builder.accept(index + 1);
        builder.accept(index + 2);
        builder.accept(index + 2);
        builder.accept(index + 3);
        builder.accept(index);
    });

    private static boolean available;
    private static boolean failed;
    private static int program;
    private static int locTransform;
    private static int locNormal;
    private static int locCount;
    private static int staging;
    private static int stagingCapacity;
    private static final int[] destBuffers = new int[RING];
    private static final int[] destVaos = new int[RING];
    private static final int[] destCaps = new int[RING];
    private static int ringIndex;
    private static final FloatBuffer MAT4 = MatrixUtils.createFloatBuffer(16);
    private static final FloatBuffer MAT3 = MatrixUtils.createFloatBuffer(9);
    private static ByteBuffer readback;

    private AbstractGLComputeTransform() {
    }

    public static boolean isAvailable() {
        if (failed) {
            return false;
        }
        if (available) {
            return true;
        }
        if (!AbstractGLCapabilities.GL_COMPUTE_SHADER) {
            failed = true;
            return false;
        }
        try {
            int shader = GL20.glCreateShader(GL43.GL_COMPUTE_SHADER);
            GL20.glShaderSource(shader, SOURCE);
            GL20.glCompileShader(shader);
            if (GL20.glGetShaderi(shader, GL20.GL_COMPILE_STATUS) == 0) {
                ModLog.warn("AW compute compile failed: {}", GL20.glGetShaderInfoLog(shader));
                GL20.glDeleteShader(shader);
                failed = true;
                return false;
            }
            program = GL20.glCreateProgram();
            GL20.glAttachShader(program, shader);
            GL20.glLinkProgram(program);
            GL20.glDeleteShader(shader);
            if (GL20.glGetProgrami(program, GL20.GL_LINK_STATUS) == 0) {
                ModLog.warn("AW compute link failed: {}", GL20.glGetProgramInfoLog(program));
                GL20.glDeleteProgram(program);
                program = 0;
                failed = true;
                return false;
            }
            locTransform = GL20.glGetUniformLocation(program, "uTransform");
            locNormal = GL20.glGetUniformLocation(program, "uNormal");
            locCount = GL20.glGetUniformLocation(program, "uCount");
            staging = GL15.glGenBuffers();
            for (int i = 0; i < RING; ++i) {
                destBuffers[i] = GL15.glGenBuffers();
                destVaos[i] = GL30.glGenVertexArrays();
            }
            available = true;
            ModLog.info("AW compute vertex transform ready");
            return true;
        } catch (Throwable t) {
            ModLog.warn("AW compute init failed: {}", t.toString());
            failed = true;
            return false;
        }
    }

    public static boolean draw(IMeshData mesh, OpenPoseStack.Pose pose) {
        if (!isAvailable() || mesh.gpuBufferId() <= 0 || mesh.format().byteSize() != STRIDE) {
            return false;
        }
        int count = mesh.vertexCount();
        if (count <= 0) {
            return false;
        }
        int bytes = count * STRIDE;
        copyToStaging(mesh.gpuBufferId(), mesh.gpuByteOffset(), bytes);
        int slot = ringIndex;
        ringIndex = (ringIndex + 1) % RING;
        ensureDest(slot, bytes);
        INDEXER.ensureCapacity(count);

        int previous = GL20.glGetInteger(GL20.GL_CURRENT_PROGRAM);
        GL20.glUseProgram(program);
        pose.pose().store(MAT4);
        GL20.glUniformMatrix4fv(locTransform, false, MAT4);
        pose.normal().store(MAT3);
        GL20.glUniformMatrix3fv(locNormal, false, MAT3);
        GL30.glUniform1ui(locCount, count);

        GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 0, staging);
        GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 1, destBuffers[slot]);
        GL43.glDispatchCompute((count + 63) / 64, 1, 1);
        GL42.glMemoryBarrier(GL42.GL_VERTEX_ATTRIB_ARRAY_BARRIER_BIT | GL43.GL_SHADER_STORAGE_BARRIER_BIT);
        GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 0, 0);
        GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 1, 0);
        GL20.glUseProgram(previous);

        GL30.glBindVertexArray(destVaos[slot]);
        INDEXER.bind();
        if (mesh.format().mode() == moe.plushie.armourers_workshop.api.client.IVertexFormat.Mode.QUADS) {
            GL15.glDrawElements(GL15.GL_TRIANGLES, INDEXER.stride(count), INDEXER.type(), 0);
        } else {
            GL15.glDrawArrays(GL15.GL_TRIANGLES, 0, count);
        }
        GL30.glBindVertexArray(0);
        return true;
    }

    public static ByteBuffer transform(IMeshData mesh, OpenPoseStack.Pose pose) {
        if (!isAvailable() || mesh.gpuBufferId() <= 0 || mesh.format().byteSize() != STRIDE) {
            return null;
        }
        int count = mesh.vertexCount();
        if (count <= 0) {
            return null;
        }
        int bytes = count * STRIDE;
        copyToStaging(mesh.gpuBufferId(), mesh.gpuByteOffset(), bytes);
        int slot = ringIndex;
        ringIndex = (ringIndex + 1) % RING;
        ensureDest(slot, bytes);

        int previous = GL20.glGetInteger(GL20.GL_CURRENT_PROGRAM);
        GL20.glUseProgram(program);
        pose.pose().store(MAT4);
        GL20.glUniformMatrix4fv(locTransform, false, MAT4);
        pose.normal().store(MAT3);
        GL20.glUniformMatrix3fv(locNormal, false, MAT3);
        GL30.glUniform1ui(locCount, count);
        GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 0, staging);
        GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 1, destBuffers[slot]);
        GL43.glDispatchCompute((count + 63) / 64, 1, 1);
        GL42.glMemoryBarrier(GL43.GL_SHADER_STORAGE_BARRIER_BIT | GL42.GL_BUFFER_UPDATE_BARRIER_BIT);
        GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 0, 0);
        GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 1, 0);
        GL20.glUseProgram(previous);

        if (readback == null || readback.capacity() < bytes) {
            if (readback != null) {
                MemoryUtil.memFree(readback);
            }
            readback = MemoryUtil.memAlloc(Math.max(bytes, STRIDE * 1024));
        }
        readback.clear();
        readback.limit(bytes);
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, destBuffers[slot]);
        GL15.glGetBufferSubData(GL15.GL_ARRAY_BUFFER, 0, readback);
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
        readback.position(0);
        return readback;
    }

    private static void copyToStaging(int src, int offset, int bytes) {
        if (bytes > stagingCapacity) {
            stagingCapacity = Math.max(bytes, STRIDE * 1024);
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, staging);
            GL15.glBufferData(GL15.GL_ARRAY_BUFFER, stagingCapacity, GL15.GL_DYNAMIC_COPY);
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
        }
        GL15.glBindBuffer(GL31.GL_COPY_READ_BUFFER, src);
        GL15.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, staging);
        GL31.glCopyBufferSubData(GL31.GL_COPY_READ_BUFFER, GL31.GL_COPY_WRITE_BUFFER, offset, 0, bytes);
        GL15.glBindBuffer(GL31.GL_COPY_READ_BUFFER, 0);
        GL15.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, 0);
    }

    private static void ensureDest(int slot, int bytes) {
        if (bytes <= destCaps[slot]) {
            return;
        }
        int cap = Math.max(bytes, STRIDE * 1024);
        destCaps[slot] = cap;
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, destBuffers[slot]);
        GL15.glBufferData(GL15.GL_ARRAY_BUFFER, cap, GL15.GL_DYNAMIC_DRAW);
        GL30.glBindVertexArray(destVaos[slot]);
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, destBuffers[slot]);
        INDEXER.bind();
        AbstractGLVertexBufferImpl.setupBufferState(EntityFormat.INSTANCE, 0);
        GL30.glBindVertexArray(0);
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
    }

    private enum EntityFormat implements moe.plushie.armourers_workshop.api.client.IVertexFormat {
        INSTANCE;

        @Override
        public Mode mode() {
            return Mode.QUADS;
        }

        @Override
        public int byteSize() {
            return STRIDE;
        }

        @Override
        public com.mojang.blaze3d.vertex.VertexFormat get() {
            return com.mojang.blaze3d.vertex.DefaultVertexFormat.NEW_ENTITY;
        }
    }
}
