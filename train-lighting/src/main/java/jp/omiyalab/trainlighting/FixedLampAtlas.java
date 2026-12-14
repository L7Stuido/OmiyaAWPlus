package jp.omiyalab.trainlighting;

import java.util.BitSet;
import static org.lwjgl.opengl.GL11.*;
import static org.lwjgl.opengl.GL30.*;

/** Four disk samples, each with six 64x64 faces, in a two-dimensional integer texture. */
final class FixedLampAtlas implements AutoCloseable {
    private static final int WIDTH=6*FixedLampBake.SIDE, HEIGHT=4*FixedLampBake.SIDE;
    private final BitSet occupied=new BitSet();
    // Four independent point-light cubemaps share one area-light tile.
    private final BitSet pointSlots=new BitSet();
    private static final int MAX_POINT_MAPS=128;
    boolean hasPointSpace() { return pointSlots.cardinality()<MAX_POINT_MAPS; }
    private int texture,columns,rows,maxSize;

    int texture() { return texture; }

    int upload(int previousSlot,int[] words) {
        boolean point=words.length==WIDTH*HEIGHT;
        if (!point && words.length!=WIDTH*HEIGHT*4) throw new IllegalArgumentException("Invalid fixed lamp map size");
        boolean clear=true;
        for (int i=0;i<words.length;i+=4) {
            if (words[i]!=Float.floatToRawIntBits(Float.POSITIVE_INFINITY) || words[i+1]!=-1 || words[i+3]<0) {
                clear=false;
                break;
            }
        }
        if (clear) {
            if (point) releasePoint(previousSlot); else release(previousSlot);
            return -2;
        }
        int slot;
        int row=0;
        if (point) {
            if (previousSlot<0 && !hasPointSpace()) return -1;
            int id=previousSlot;
            if (id<0) {
                for (int i=pointSlots.nextSetBit(0);i>=0;i=pointSlots.nextSetBit((i|3)+1)) {
                    int free=pointSlots.nextClearBit(i&~3);
                    if (free/4==i/4) { id=free; break; }
                }
                if (id<0) id=4*occupied.nextClearBit(0);
            }
            slot=id/4;
            row=id%4;
        } else slot=previousSlot>=0 ? previousSlot : occupied.nextClearBit(0);
        int previousBinding=glGetInteger(GL_TEXTURE_BINDING_2D), oldTexture=texture;
        try {
            if (slot>=columns*rows && !grow(slot+1)) return -1;
            glBindTexture(GL_TEXTURE_2D,texture);
            glTexSubImage2D(GL_TEXTURE_2D,0,WIDTH*(slot%columns),HEIGHT*(slot/columns)+row*(HEIGHT/4),
                    WIDTH,point ? HEIGHT/4 : HEIGHT,GL_RGBA_INTEGER,GL_UNSIGNED_INT,words);
            occupied.set(slot);
            if (point) { pointSlots.set(slot*4+row); return slot*4+row; }
            return slot;
        } finally {
            glBindTexture(GL_TEXTURE_2D,oldTexture!=0 && previousBinding==oldTexture ? texture : previousBinding);
        }
    }

    private boolean grow(int minimum) {
        if (maxSize==0) maxSize=glGetInteger(GL_MAX_TEXTURE_SIZE);
        int maxCols=maxSize/WIDTH, maxRows=maxSize/HEIGHT;
        int capacity=maxCols*maxRows;
        if (minimum>capacity) return false;
        int target=Math.min(capacity,Math.max(minimum,columns*rows*2));
        int newCols=Math.min(maxCols,(int)Math.ceil(Math.sqrt(target)));
        newCols=Math.max(newCols,(target+maxRows-1)/maxRows);
        int newRows=(target+newCols-1)/newCols;
        int larger=glGenTextures();
        glBindTexture(GL_TEXTURE_2D,larger);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MIN_FILTER,GL_NEAREST);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MAG_FILTER,GL_NEAREST);
        glTexImage2D(GL_TEXTURE_2D,0,GL_RGBA32UI,newCols*WIDTH,newRows*HEIGHT,0,GL_RGBA_INTEGER,GL_UNSIGNED_INT,0L);
        if (glGetTexLevelParameteri(GL_TEXTURE_2D,0,GL_TEXTURE_WIDTH)==0) {
            glDeleteTextures(larger);
            return false;
        }
        if (texture!=0) {
            int previousFbo=glGetInteger(GL_READ_FRAMEBUFFER_BINDING);
            int fbo=glGenFramebuffers();
            try {
                glBindFramebuffer(GL_READ_FRAMEBUFFER,fbo);
                glFramebufferTexture2D(GL_READ_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,GL_TEXTURE_2D,texture,0);
                for (int i=occupied.nextSetBit(0);i>=0;i=occupied.nextSetBit(i+1)) {
                    glCopyTexSubImage2D(GL_TEXTURE_2D,0,WIDTH*(i%newCols),HEIGHT*(i/newCols),
                            WIDTH*(i%columns),HEIGHT*(i/columns),WIDTH,HEIGHT);
                }
            } finally {
                glBindFramebuffer(GL_READ_FRAMEBUFFER,previousFbo);
                glDeleteFramebuffers(fbo);
            }
            glDeleteTextures(texture);
        }
        texture=larger; columns=newCols; rows=newRows;
        return true;
    }

    void release(int slot) {
        if (slot>=0) occupied.clear(slot);
    }

    void releasePoint(int id) {
        if (id<0) return;
        pointSlots.clear(id);
        int next=pointSlots.nextSetBit(id&~3);
        if (next<0 || next/4!=id/4) occupied.clear(id/4);
    }

    @Override public void close() {
        if (texture!=0) glDeleteTextures(texture);
        texture=columns=rows=maxSize=0;
        occupied.clear();
        pointSlots.clear();
    }
}
