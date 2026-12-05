package jp.omiyalab.trainlighting;

import java.util.Arrays;
import static org.lwjgl.opengl.GL11.*;
import static org.lwjgl.opengl.GL30.*;

/** Packed RGBA32UI rows. Floats use their bit representation alongside exact integer addresses. */
final class DoorTable {
    int texture;
    private int width, height, size;
    private int[] words = new int[64];
    private boolean dirty;
    private int uploadedSize = -1;

    void clear() { size = 0; }
    int texels() { return size / 4; }
    void vec(float x, float y, float z, int w) {
        put(Float.floatToRawIntBits(x), Float.floatToRawIntBits(y), Float.floatToRawIntBits(z), w);
    }
    void put(int a, int b, int c, int d) {
        if (size == words.length) words = Arrays.copyOf(words, Math.multiplyExact(size, 2));
        dirty |= words[size] != a || words[size+1] != b || words[size+2] != c || words[size+3] != d;
        words[size++] = a; words[size++] = b; words[size++] = c; words[size++] = d;
    }
    void upload() {
        if (!dirty && uploadedSize == size) return;
        int prev = glGetInteger(GL_TEXTURE_BINDING_2D);
        try {
            if (texture == 0) {
                texture = glGenTextures();
                glBindTexture(GL_TEXTURE_2D, texture);
                glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
                glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
            } else glBindTexture(GL_TEXTURE_2D, texture);
            if (Math.max(1,texels()) > (long)width * height) {
                int max = glGetInteger(GL_MAX_TEXTURE_SIZE);
                width = Math.min(max, Math.max(1, texels()));
                height = Math.max(1, (int)((texels() + (long)width - 1) / width));
                if (height > max) throw new IllegalArgumentException("Door texture exceeds GL_MAX_TEXTURE_SIZE");
                glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA32UI, width, height, 0, GL_RGBA_INTEGER, GL_UNSIGNED_INT, 0L);
            }
            if (size > 0) {
                int rows = (texels() + width - 1) / width;
                int needed = Math.multiplyExact(4,Math.multiplyExact(rows,width));
                if (words.length < needed) words=Arrays.copyOf(words,needed);
                glTexSubImage2D(GL_TEXTURE_2D,0,0,0,width,rows,GL_RGBA_INTEGER,GL_UNSIGNED_INT,words);
            }
            dirty = false;
            uploadedSize = size;
        } finally { glBindTexture(GL_TEXTURE_2D, prev); }
    }
    void close() {
        if (texture != 0) glDeleteTextures(texture);
        texture = width = height = size = 0;
        words = new int[64];
        dirty = false;
        uploadedSize = -1;
    }
}
