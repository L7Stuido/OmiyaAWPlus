package jp.omiyalab.trainlighting;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.util.Arrays;
import java.util.List;
import org.lwjgl.system.MemoryUtil;
import static org.lwjgl.opengl.GL11.*;
import static org.lwjgl.opengl.GL12.*;
import static org.lwjgl.opengl.GL30.GL_RGBA32F;

/** Six RGB irradiance volumes per tile. Groups of eight nearby cabins share a broad-phase bound. */
final class CabinAtlas implements AutoCloseable {
    private static final int GROUP=8;
    private static final int X=CabinField.X, Y=CabinField.Y, DEPTH=6*CabinField.Z;
    private static final int BYTES=X*Y*DEPTH*3;
    private int atlas, table, columns, rows, layers, tableWidth, tableHeight, max3D, max2D, count;
    private byte[][] uploaded = {};
    private final int[] legacyTextures=new int[LocalLights.CABINS];
    private final byte[][] legacyFields=new byte[LocalLights.CABINS][];
    private ByteBuffer pixels;
    private FloatBuffer transforms;
    private FloatBuffer uploadedTransforms;

    int texture() { return atlas; }
    int table() { return table; }
    int count() { return count; }

    int legacyTexture(int slot) {
        if (slot>=count) return 0;
        if (legacyFields[slot]==uploaded[slot]) return legacyTextures[slot];
        int previous=glGetInteger(GL_TEXTURE_BINDING_3D);
        try (var unpack=new LightTextureUpload()) {
            if (legacyTextures[slot]==0) {
                legacyTextures[slot]=glGenTextures();
                glBindTexture(GL_TEXTURE_3D,legacyTextures[slot]);
                glTexParameteri(GL_TEXTURE_3D,GL_TEXTURE_MIN_FILTER,GL_LINEAR);
                glTexParameteri(GL_TEXTURE_3D,GL_TEXTURE_MAG_FILTER,GL_LINEAR);
                for (int axis:new int[]{GL_TEXTURE_WRAP_S,GL_TEXTURE_WRAP_T,GL_TEXTURE_WRAP_R})
                    glTexParameteri(GL_TEXTURE_3D,axis,GL_CLAMP_TO_EDGE);
                glTexImage3D(GL_TEXTURE_3D,0,GL_RGB8,X,Y,DEPTH,0,GL_RGB,GL_UNSIGNED_BYTE,0L);
            } else glBindTexture(GL_TEXTURE_3D,legacyTextures[slot]);
            pixels.clear().put(uploaded[slot],0,BYTES).flip();
            glTexSubImage3D(GL_TEXTURE_3D,0,0,0,0,X,Y,DEPTH,GL_RGB,GL_UNSIGNED_BYTE,pixels);
            legacyFields[slot]=uploaded[slot];
            return legacyTextures[slot];
        } finally { glBindTexture(GL_TEXTURE_3D,previous); }
    }

    private boolean fieldSpace;

    void update(List<Cabin> cabins,WorldLightField world) {
        if (cabins.isEmpty() && count==0 && atlas!=0 && !world.active()) return;
        int old3D=glGetInteger(GL_TEXTURE_BINDING_3D), old2D=glGetInteger(GL_TEXTURE_BINDING_2D);
        try {
            if (atlas==0) {
                max3D=glGetInteger(GL_MAX_3D_TEXTURE_SIZE);
                max2D=glGetInteger(GL_MAX_TEXTURE_SIZE);
                atlas=glGenTextures();
                glBindTexture(GL_TEXTURE_3D,atlas);
                glTexParameteri(GL_TEXTURE_3D,GL_TEXTURE_MIN_FILTER,GL_LINEAR);
                glTexParameteri(GL_TEXTURE_3D,GL_TEXTURE_MAG_FILTER,GL_LINEAR);
                for (int axis:new int[]{GL_TEXTURE_WRAP_S,GL_TEXTURE_WRAP_T,GL_TEXTURE_WRAP_R})
                    glTexParameteri(GL_TEXTURE_3D,axis,GL_CLAMP_TO_EDGE);
                table=glGenTextures();
                glBindTexture(GL_TEXTURE_2D,table);
                glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MIN_FILTER,GL_NEAREST);
                glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MAG_FILTER,GL_NEAREST);
                pixels=MemoryUtil.memAlloc(BYTES);
            } else {
                glBindTexture(GL_TEXTURE_3D,atlas);
                glBindTexture(GL_TEXTURE_2D,table);
            }
            boolean expand=world.active() && !fieldSpace;
            fieldSpace|=world.active();
            int availableDepth=max3D-(fieldSpace ? WorldLightField.DEPTH : 0);
            long capacity=(long)(max3D/X)*(max3D/Y)*(availableDepth/DEPTH);
            count=(int)Math.min(cabins.size(),Math.min(capacity,(long)max2D*max2D*GROUP/(6*GROUP+2)));
            int required=Math.max(1,count);
            boolean resized=expand || required>uploaded.length;
            if (resized) resizeAtlas(required);
            if (world.active()) world.upload(layers*DEPTH,pixels,resized);
            int texels=6*required+2*((required+GROUP-1)/GROUP);
            if (texels>(long)tableWidth*tableHeight) resizeTable(texels);
            transforms.clear();
            for (int i=0; i<count; i++) {
                var cabin=cabins.get(i);
                if (i%GROUP==0) writeGroupBounds(cabins,i);
                byte[] field=cabin.fieldPixels();
                if (uploaded[i]!=field) {
                    pixels.clear().put(field,0,BYTES).flip();
                    glTexSubImage3D(GL_TEXTURE_3D,0,(i%columns)*X,(i/columns%rows)*Y,
                            (i/columns/rows)*DEPTH,X,Y,DEPTH,GL_RGB,GL_UNSIGNED_BYTE,pixels);
                    uploaded[i]=field;
                }
                var lo=cabin.lightingMin;
                var hi=cabin.lightingMax;
                transforms.put(lo.x).put(lo.y).put(lo.z).put(cabin.dz?1:0);
                transforms.put(hi.x).put(hi.y).put(hi.z).put(OcclusionBodies.id(cabin.body));
                int offset=transforms.position();
                cabin.worldToCabin.get(offset,transforms);
                transforms.position(offset+16);
            }
            Arrays.fill(uploaded,count,uploaded.length,null);
            if (count>0) {
                transforms.flip();
                if (!transforms.equals(uploadedTransforms)) {
                    uploadedTransforms.clear().put(transforms).flip();
                    int usedRows=(texels+tableWidth-1)/tableWidth;
                    transforms.limit(usedRows*tableWidth*4).position(0);
                    glTexSubImage2D(GL_TEXTURE_2D,0,0,0,tableWidth,usedRows,GL_RGBA,GL_FLOAT,transforms);
                }
            }
        } finally {
            glBindTexture(GL_TEXTURE_2D,old2D);
            glBindTexture(GL_TEXTURE_3D,old3D);
        }
    }

    private void writeGroupBounds(List<Cabin> cabins,int start) {
        float x0=Float.POSITIVE_INFINITY,y0=x0,z0=x0,x1=Float.NEGATIVE_INFINITY,y1=x1,z1=x1;
        for (int i=start; i<Math.min(start+GROUP,count); i++) {
            var c=cabins.get(i);
            x0=Math.min(x0,c.lightingMin.x); y0=Math.min(y0,c.lightingMin.y); z0=Math.min(z0,c.lightingMin.z);
            x1=Math.max(x1,c.lightingMax.x); y1=Math.max(y1,c.lightingMax.y); z1=Math.max(z1,c.lightingMax.z);
        }
        transforms.put(x0).put(y0).put(z0).put(0);
        transforms.put(x1).put(y1).put(z1).put(0);
    }

    private void resizeAtlas(int required) {
        int tail=fieldSpace ? WorldLightField.DEPTH : 0;
        int maxCols=max3D/X, maxRows=max3D/Y, maxLayers=(max3D-tail)/DEPTH;
        int grow=(int)Math.min((long)maxCols*maxRows*maxLayers, Math.max(required,2L*uploaded.length));
        columns=Math.min(maxCols,(int)Math.ceil(Math.sqrt(grow)));
        rows=Math.min(maxRows,(grow+columns-1)/columns);
        if (fieldSpace) {
            columns=Math.max(columns,(WorldLightField.WIDTH+X-1)/X);
            rows=Math.max(rows,(WorldLightField.HEIGHT+Y-1)/Y);
        }
        layers=(grow+columns*rows-1)/(columns*rows);
        glTexImage3D(GL_TEXTURE_3D,0,GL_RGB8,X*columns,Y*rows,DEPTH*layers+tail,0,GL_RGB,GL_UNSIGNED_BYTE,0L);
        uploaded=new byte[columns*rows*layers][];
    }

    private void resizeTable(int needed) {
        tableWidth=Math.min(max2D,Integer.highestOneBit(Math.min(needed,max2D)-1)<<1);
        tableHeight=(needed+tableWidth-1)/tableWidth;
        if (transforms!=null) MemoryUtil.memFree(transforms);
        transforms=MemoryUtil.memAllocFloat(Math.multiplyExact(4,Math.multiplyExact(tableWidth,tableHeight)));
        uploadedTransforms=FloatBuffer.allocate(transforms.capacity()).limit(0);
        glTexImage2D(GL_TEXTURE_2D,0,GL_RGBA32F,tableWidth,tableHeight,0,GL_RGBA,GL_FLOAT,0L);
    }

    @Override public void close() {
        for (int i=0;i<legacyTextures.length;i++) {
            if (legacyTextures[i]!=0) glDeleteTextures(legacyTextures[i]);
            legacyTextures[i]=0;
            legacyFields[i]=null;
        }
        if (atlas!=0) glDeleteTextures(atlas);
        if (table!=0) glDeleteTextures(table);
        if (pixels!=null) MemoryUtil.memFree(pixels);
        if (transforms!=null) MemoryUtil.memFree(transforms);
        atlas=table=count=tableWidth=tableHeight=0;
        fieldSpace=false;
        uploaded=new byte[0][];
        pixels=null;
        transforms=null;
        uploadedTransforms=null;
    }
}
