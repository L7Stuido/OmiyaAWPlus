package jp.omiyalab.trainlighting;

import static org.lwjgl.opengl.GL11.*;
import static org.lwjgl.opengl.GL12.*;
import static org.lwjgl.opengl.GL15.glBindBuffer;
import static org.lwjgl.opengl.GL21.*;

/** Lighting uses tightly packed client memory, even after a partial atlas upload. */
final class LightTextureUpload implements AutoCloseable {
    private static final int[] PARAMETERS={GL_UNPACK_ALIGNMENT, GL_UNPACK_ROW_LENGTH,
            GL_UNPACK_IMAGE_HEIGHT, GL_UNPACK_SKIP_PIXELS, GL_UNPACK_SKIP_ROWS, GL_UNPACK_SKIP_IMAGES,
            GL_UNPACK_SWAP_BYTES};
    private final int[] previous=new int[PARAMETERS.length];
    private final int buffer=glGetInteger(GL_PIXEL_UNPACK_BUFFER_BINDING);

    LightTextureUpload() {
        if (buffer!=0) glBindBuffer(GL_PIXEL_UNPACK_BUFFER,0);
        for (int i=0;i<PARAMETERS.length;i++) {
            previous[i]=glGetInteger(PARAMETERS[i]);
            int value=PARAMETERS[i]==GL_UNPACK_ALIGNMENT ? 1 : 0;
            if (previous[i]!=value) glPixelStorei(PARAMETERS[i],value);
        }
    }

    @Override public void close() {
        for (int i=0;i<PARAMETERS.length;i++) {
            int value=PARAMETERS[i]==GL_UNPACK_ALIGNMENT ? 1 : 0;
            if (previous[i]!=value) glPixelStorei(PARAMETERS[i],previous[i]);
        }
        if (buffer!=0) glBindBuffer(GL_PIXEL_UNPACK_BUFFER,buffer);
    }
}
