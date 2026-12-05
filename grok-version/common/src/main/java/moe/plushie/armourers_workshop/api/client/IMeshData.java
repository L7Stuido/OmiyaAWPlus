package moe.plushie.armourers_workshop.api.client;

import java.nio.ByteBuffer;

public interface IMeshData {

    interface OrderedFaces extends IMeshData {
        void drawFaces(int[] firstVertices, int from, int to);
    }

    ByteBuffer bytes();

    IVertexFormat format();

    int vertexCount();

    default int gpuBufferId() {
        return -1;
    }

    default int gpuByteOffset() {
        return 0;
    }

    default void retain() {
    }

    default void release() {
    }
}
