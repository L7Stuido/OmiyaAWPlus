package moe.plushie.armourers_workshop.core.client.other;

import moe.plushie.armourers_workshop.api.client.IMeshData;
import moe.plushie.armourers_workshop.api.client.IVertexFormat;
import moe.plushie.armourers_workshop.core.math.OpenPoseStack;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;

public final class DynamicSkinMesh implements IMeshData, Runnable {

    private static int sharedIbo;
    private static int sharedIndexCapacity;

    private final ByteBuffer local;
    private final ByteBuffer scratch;
    private final IVertexFormat format;
    private final int vertexCount;
    private final int stride;

    private int vbo;
    private int vao = -1;

    public DynamicSkinMesh(ByteBuffer local, int vertexCount, IVertexFormat format) {
        this.local = local;
        this.vertexCount = vertexCount;
        this.format = format;
        this.stride = format.byteSize();
        this.scratch = MemoryUtil.memAlloc(local.remaining());
        this.vbo = GL15.glGenBuffers();
    }

    public void transform(OpenPoseStack.Pose pose) {
        scratch.clear();
        scratch.put(local.duplicate());
        scratch.flip();
        var pos = new float[]{0, 0, 0, 1};
        var nrm = new float[]{0, 0, 0};
        int limit = vertexCount * stride;
        for (int offset = 0; offset + 12 <= limit; offset += stride) {
            pos[0] = scratch.getFloat(offset);
            pos[1] = scratch.getFloat(offset + 4);
            pos[2] = scratch.getFloat(offset + 8);
            pos[3] = 1;
            pose.pose().multiply(pos);
            scratch.putFloat(offset, pos[0]);
            scratch.putFloat(offset + 4, pos[1]);
            scratch.putFloat(offset + 8, pos[2]);
            int nrmOff = offset + stride - 4;
            if (nrmOff + 3 <= limit) {
                nrm[0] = scratch.get(nrmOff) / 127.0f;
                nrm[1] = scratch.get(nrmOff + 1) / 127.0f;
                nrm[2] = scratch.get(nrmOff + 2) / 127.0f;
                pose.normal().multiply(nrm);
                scratch.put(nrmOff, (byte) (nrm[0] * 127.0f));
                scratch.put(nrmOff + 1, (byte) (nrm[1] * 127.0f));
                scratch.put(nrmOff + 2, (byte) (nrm[2] * 127.0f));
            }
        }
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, vbo);
        GL15.glBufferData(GL15.GL_ARRAY_BUFFER, scratch, GL15.GL_STREAM_DRAW);
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
        ensureIndex(vertexCount);
        ensureVao();
    }

    @Override
    public void run() {
        if (vao < 0 || sharedIbo == 0) {
            return;
        }
        GL30.glBindVertexArray(vao);
        GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, sharedIbo);
        GL15.glDrawElements(GL15.GL_TRIANGLES, indexCount(vertexCount), GL15.GL_UNSIGNED_INT, 0);
        GL30.glBindVertexArray(0);
    }

    public void close() {
        if (vao >= 0) {
            GL30.glDeleteVertexArrays(vao);
            vao = -1;
        }
        if (vbo != 0) {
            GL15.glDeleteBuffers(vbo);
            vbo = 0;
        }
        MemoryUtil.memFree(scratch);
    }

    @Override
    public ByteBuffer bytes() {
        return scratch;
    }

    @Override
    public IVertexFormat format() {
        return format;
    }

    @Override
    public int vertexCount() {
        return vertexCount;
    }

    private void ensureVao() {
        if (vao >= 0) {
            return;
        }
        vao = GL30.glGenVertexArrays();
        GL30.glBindVertexArray(vao);
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, vbo);
        bindIndex();
        moe.plushie.armourers_workshop.compat.client.platform.opnegl.AbstractGLVertexBufferImpl.setupBufferState(format, 0);
        GL30.glBindVertexArray(0);
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
    }

    private static void ensureIndex(int vertexCount) {
        if (sharedIndexCapacity >= vertexCount) {
            return;
        }
        if (sharedIbo == 0) {
            sharedIbo = GL15.glGenBuffers();
        }
        int quads = vertexCount / 4;
        var buffer = MemoryUtil.memAlloc(quads * 6 * Integer.BYTES);
        for (int i = 0; i < quads; ++i) {
            int base = i * 4;
            buffer.putInt(base);
            buffer.putInt(base + 1);
            buffer.putInt(base + 2);
            buffer.putInt(base + 2);
            buffer.putInt(base + 3);
            buffer.putInt(base);
        }
        buffer.flip();
        GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, sharedIbo);
        GL15.glBufferData(GL15.GL_ELEMENT_ARRAY_BUFFER, buffer, GL15.GL_STATIC_DRAW);
        MemoryUtil.memFree(buffer);
        sharedIndexCapacity = vertexCount;
    }

    private static void bindIndex() {
        if (sharedIbo != 0) {
            GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, sharedIbo);
        }
    }

    private static int indexCount(int vertexCount) {
        return vertexCount / 4 * 6;
    }
}
