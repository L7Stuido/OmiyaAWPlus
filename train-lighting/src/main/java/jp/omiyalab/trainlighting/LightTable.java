package jp.omiyalab.trainlighting;

import java.nio.FloatBuffer;
import java.util.List;
import org.joml.Vector4f;
import org.lwjgl.system.MemoryUtil;
import static org.lwjgl.opengl.GL11.*;
import static org.lwjgl.opengl.GL30.GL_RGBA32F;

/** Two bounding-box texels per group, followed by the group's three-texel lamps. */
final class LightTable implements AutoCloseable {
    // Sixteen is the texture indexing group size, not a total light limit.
    private static final int GROUP = 16;
    private int texture, width, height, maxSize, count;
    private final LightGrid grid = new LightGrid();
    private final java.util.ArrayList<LocalLights.Slot> previousLights = new java.util.ArrayList<>();
    private float[] uploadedGrid = LightGrid.EMPTY;
    private final java.util.ArrayList<org.joml.Matrix4f> uploadedPoses = new java.util.ArrayList<>();
    private int bodyBase;
    private int ownerBase;
    private int[] uploadedOwners={};
    private float[] groupBounds = {};
    private int cursor;
    private FloatBuffer buffer;

    int texture() { return texture; }
    int count() { return count; }

    boolean gridEnabled() { return uploadedGrid.length != 0; }
    int bodyTableBase() { return bodyBase; }
    int ownerTableBase() { return ownerBase; }

    void upload(List<LocalLights.Slot> lights) { upload(lights,false); }

    void upload(List<LocalLights.Slot> lights,boolean indexed) {
        upload(lights,lights,List.of(),indexed);
    }

    void upload(List<LocalLights.Slot> world,List<LocalLights.Slot> local,List<org.joml.Matrix4f> poses,boolean indexed) {
        upload(world,local,poses,indexed,null);
    }

    void upload(List<LocalLights.Slot> world,List<LocalLights.Slot> local,List<org.joml.Matrix4f> poses,boolean indexed,
                it.unimi.dsi.fastutil.ints.IntList owners) {
        List<LocalLights.Slot> lights=world;
        if (texture != 0 && lights.isEmpty() && count == 0) return;
        if (maxSize == 0) maxSize = glGetInteger(GL_MAX_TEXTURE_SIZE);
        // GLSL texel indices are signed 32-bit. The device sets the storage limit.
        long capacity = Math.min((long)maxSize * maxSize, Integer.MAX_VALUE);
        int groupCost=5*GROUP+2+(owners==null ? 0 : GROUP/4);
        int fullGroups=(int)(capacity/groupCost);
        int tail=(int)(capacity%groupCost);
        int tailCount=Math.max(0,(tail-2)/5);
        while (owners!=null && 2+5*tailCount+(tailCount+3)/4>tail && tailCount>0) tailCount--;
        count=Math.min(lights.size(),fullGroups*GROUP+tailCount);
        int gridBase = (int)(5L * count + 2L * ((count + GROUP - 1) / GROUP));
        int groups=(count+GROUP-1)/GROUP;
        long bodySize=3L*poses.size()+4L*groups;
        // Pose indices use signed 24-bit-exact float integers. Oversize scenes use the full world-space encoding.
        int ownerSize=owners==null ? 0 : (count+3)/4;
        boolean mounted=indexed && !poses.isEmpty() && poses.size()<1<<24 && bodySize<=capacity-gridBase-ownerSize;
        if (mounted) lights=local;
        int reserved=mounted ? (int)bodySize : 0;
        // Receivers query world cells even when lamp vertices are stored relative to a moving body.
        var suffix = indexed ? grid.update(world,lights,count,(int)(capacity-gridBase-reserved-ownerSize)) : LightGrid.EMPTY;
        int nextBase=mounted ? gridBase+suffix.length/4 : 0;
        int nextOwnerBase=ownerSize>0 ? gridBase+suffix.length/4+reserved : 0;
        long used=Math.max(1L,(long)gridBase+suffix.length/4+reserved+ownerSize);
        boolean resized=used>(long)width*height;
        boolean layout=resized || previousLights.size()!=count || (nextBase==0)!=(bodyBase==0);
        boolean poseLayout=layout || nextBase!=bodyBase || poses.size()!=uploadedPoses.size();
        boolean ownersDirty=nextOwnerBase!=ownerBase || resized;
        if (ownerSize>0 && !ownersDirty) {
            for (int i=0;i<count && !ownersDirty;i++) ownersDirty=i>=uploadedOwners.length || uploadedOwners[i]!=owners.getInt(i);
        }
        if (!ownersDirty && !layout && suffix==uploadedGrid && previousLights.equals(lights) && (!mounted || !poseLayout && poses.equals(uploadedPoses))) return;
        if (groupBounds.length!=6*groups) groupBounds=new float[6*groups];
        int previous = glGetInteger(GL_TEXTURE_BINDING_2D);
        try {
            if (texture == 0) {
                texture = glGenTextures();
                glBindTexture(GL_TEXTURE_2D, texture);
                glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
                glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
            } else {
                glBindTexture(GL_TEXTURE_2D, texture);
            }
            if (used > (long)width * height) {
                int newWidth = extent((int)Math.min(used, maxSize));
                if (buffer == null || newWidth != width) {
                    if (buffer != null) MemoryUtil.memFree(buffer);
                    buffer = MemoryUtil.memAllocFloat(newWidth * 4);
                }
                width = newWidth;
                height = extent((int)((used + width - 1) / width));
                glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA32F, width, height, 0, GL_RGBA, GL_FLOAT, 0L);
            }
            
            for (int start = 0; start < count; start += GROUP) {
                int end = Math.min(start + GROUP, count);
                boolean dirty=layout;
                int colourMask=0;
                for (int i=start; !dirty && i<end; i++) {
                    var previousLamp=previousLights.get(i);
                    var lamp=lights.get(i);
                    if (previousLamp.equals(lamp)) continue;
                    if (sameTransport(previousLamp,lamp)) colourMask |= 1 << (i-start);
                    else dirty=true;
                }
                if (!dirty) {
                    // Flashing and incandescent fades update only each changed lamp's RGBA texel.
                    for (int bits=colourMask; bits!=0; bits &= bits-1) {
                        int lane=Integer.numberOfTrailingZeros(bits);
                        cursor=(start/GROUP)*(GROUP*3+2)+3+3*lane;
                        put(lights.get(start+lane).color());
                        flush();
                    }
                    if (!mounted || !hasBody(lights,start,end)) continue;
                }
                cursor=(start/GROUP)*(GROUP*3+2);
                buffer.clear();
                float x0 = Float.POSITIVE_INFINITY, y0 = x0, z0 = x0;
                float x1 = Float.NEGATIVE_INFINITY, y1 = x1, z1 = x1;
                int vanillaMask = 0, clearanceMask = 0;
                for (int i = start; i < end; i++) {
                    if (lights.get(i).vanillaLight()) vanillaMask |= 1 << (i - start);
                    var lamp=lights.get(i);
                    if (lamp.shellSlot()>=0 || lamp.fixedSlot()!=-1) clearanceMask |= 1 << (i - start);
                    Vector4f p = world.get(i).position();
                    float reach=p.w;
                    if (lamp.body()>=0) {
                        var q=lamp.position();
                        float scale=Math.abs(q.x)+Math.abs(q.y)+Math.abs(q.z)+Math.abs(p.x)+Math.abs(p.y)+Math.abs(p.z)+reach;
                        reach+=.001f+scale*.00002f;
                    }
                    x0 = Math.min(x0, p.x - reach); x1 = Math.max(x1, p.x + reach);
                    y0 = Math.min(y0, p.y - reach); y1 = Math.max(y1, p.y + reach);
                    z0 = Math.min(z0, p.z - reach); z1 = Math.max(z1, p.z + reach);
                }
                int k=6*(start/GROUP);
                if (!dirty && groupBounds[k]==x0 && groupBounds[k+1]==y0 && groupBounds[k+2]==z0
                        && groupBounds[k+3]==x1 && groupBounds[k+4]==y1 && groupBounds[k+5]==z1) continue;
                groupBounds[k]=x0; groupBounds[k+1]=y0; groupBounds[k+2]=z0;
                groupBounds[k+3]=x1; groupBounds[k+4]=y1; groupBounds[k+5]=z1;
                put(x0, y0, z0, vanillaMask);
                put(x1, y1, z1, clearanceMask);
                if (!dirty) {
                    flush();
                    continue;
                }
                for (int i = start; i < end; i++) {
                    var lamp = lights.get(i);
                    put(lamp.position());
                    put(lamp.color());
                    // The dynamic shader recovers both direction and emitting radius.
                    // Keep the six legacy beam uniforms unit length.
                    var beam = lamp.beam();
                    // Point beams with adjustable reach occupy the unused sub-unit
                    // interval. Zero is a bulb, one an ordinary beam, >1 an area lens.
                    float scale = lamp.pointRangeScale()==1f ? 1f+lamp.lensRadius() : .25f/(1f+lamp.pointRangeScale());
                    put(beam.x * scale, beam.y * scale, beam.z * scale, beam.w);
                }
                flush();
                cursor=3*count+2*((count+GROUP-1)/GROUP)+2*start;
                buffer.clear();
                for (int i=start;i<end;i++) {
                    var lamp=lights.get(i);
                    if (lamp.shellSlot()==WorldBlockLights.POINT) {
                        var positive=lamp.clearance().low();
                        var negative=lamp.clearance().high();
                        put(positive.x,positive.y,positive.z,WorldBlockLights.POINT);
                        put(negative.x,negative.y,negative.z,lamp.fixedSlot());
                        continue;
                    }
                    if (lamp.fixedSlot()!=-1) {
                        // Negative tags are outside the old clearance shader's valid hull indices.
                        var x=lamp.fixedXAxis();
                        int tag=lamp.fixedSlot()==-2 ? -2 : -3-lamp.fixedSlot();
                        // Earlier packs recognize -1 as a live light and still trace moving doors.
                        var rectangle=lamp.rectangle();
                        // Rectangles always carry their two half-extents in the second texel.
                        // Settled disks retain the original one-fetch path.
                        boolean complete=lamp.fixedMode()==0 && rectangle==null;
                        put(x.x,x.y,x.z,complete ? tag : -1);
                        put(complete ? 0 : tag,rectangle==null ? 0 : rectangle.halfLength(),
                                rectangle==null ? 0 : rectangle.halfWidth(),lamp.fixedMode());
                        continue;
                    }
                    var lo=lamp.clearance().low();
                    var hi=lamp.clearance().high();
                    put(lo.x,lo.y,lo.z,lamp.shellSlot());
                    put(hi.x,hi.y,hi.z,0);
                }
                flush();
            }
            if (mounted) {
                for (int group=0;group<groups;group++) {
                    int start=group*GROUP;
                    boolean dirty=poseLayout;
                    for(int j=start;!dirty && j<Math.min(count,start+GROUP);j++)
                        dirty=previousLights.get(j).body()!=lights.get(j).body();
                    if (!dirty) continue;
                    cursor=nextBase+4*group;
                    for(int j=start;j<start+GROUP;j+=4)
                        put(bodyIndex(lights,j),bodyIndex(lights,j+1),bodyIndex(lights,j+2),bodyIndex(lights,j+3));
                    flush();
                }
                for(int i=0;i<poses.size();i++) {
                    var m=poses.get(i);
                    if (!poseLayout && m.equals(uploadedPoses.get(i))) continue;
                    cursor=nextBase+4*groups+3*i;
                    put(m.m00(),m.m10(),m.m20(),m.m30()); put(m.m01(),m.m11(),m.m21(),m.m31()); put(m.m02(),m.m12(),m.m22(),m.m32());
                    flush();
                }
            }
            if (layout || uploadedGrid!=suffix) {
                cursor=gridBase;
                buffer.clear();
                for(int i=0;i<suffix.length;) {
                    int floats=Math.min(suffix.length-i,Math.min(buffer.remaining(),(width-cursor%width)*4-buffer.position()));
                    buffer.put(suffix,i,floats);
                    i+=floats;
                    flush();
                }
            }
            if (ownerSize>0 && ownersDirty) {
                uploadedOwners=new int[ownerSize*4];
                owners.getElements(0,uploadedOwners,0,count);
                cursor=nextOwnerBase;
                for (int i=0;i<uploadedOwners.length;i+=4)
                    put(uploadedOwners[i],uploadedOwners[i+1],uploadedOwners[i+2],uploadedOwners[i+3]);
                flush();
            }
            ownerBase=nextOwnerBase;
            previousLights.clear();
            for(int i=0;i<count;i++) previousLights.add(lights.get(i));
            uploadedGrid=suffix;
            bodyBase=nextBase;
            uploadedPoses.clear();
            if (mounted) uploadedPoses.addAll(poses);
        } finally {
            glBindTexture(GL_TEXTURE_2D, previous);
        }
    }

    private static boolean hasBody(List<LocalLights.Slot> lights,int start,int end) {
        for(int i=start;i<end;i++) if(lights.get(i).body()>=0) return true;
        return false;
    }

    private static boolean sameTransport(LocalLights.Slot a,LocalLights.Slot b) {
        return a.position().equals(b.position()) && a.beam().equals(b.beam()) && a.lensRadius()==b.lensRadius()
                && a.vanillaLight()==b.vanillaLight() && a.shellSlot()==b.shellSlot() && a.clearance().equals(b.clearance())
                && a.fixedSlot()==b.fixedSlot() && a.fixedXAxis().equals(b.fixedXAxis()) && a.fixedMode()==b.fixedMode()
                && a.pointRangeScale()==b.pointRangeScale() && a.body()==b.body()
                && java.util.Objects.equals(a.rectangle(),b.rectangle());
    }

    private int bodyIndex(List<LocalLights.Slot> lights,int i) {
        return i<count ? lights.get(i).body()+1 : 0;
    }

    private int extent(int needed) {
        return needed <= 1 ? 1 : Math.min(maxSize, Integer.highestOneBit(needed - 1) << 1);
    }

    private void put(Vector4f v) { put(v.x, v.y, v.z, v.w); }
    private void put(float x, float y, float z, float w) {
        buffer.put(x).put(y).put(z).put(w);
        if (buffer.position()/4 == width-cursor%width) flush();
    }

    private void flush() {
        if (buffer.position()==0) return;
        buffer.flip();
        int texels=buffer.remaining()/4;
        glTexSubImage2D(GL_TEXTURE_2D,0,cursor%width,cursor/width,texels,1,GL_RGBA,GL_FLOAT,buffer);
        cursor+=texels;
        buffer.clear();
    }

    @Override public void close() {
        if (texture != 0) glDeleteTextures(texture);
        if (buffer != null) MemoryUtil.memFree(buffer);
        buffer = null;
        grid.close();
        previousLights.clear();
        uploadedPoses.clear();
        bodyBase=0;
        ownerBase=0;
        uploadedOwners=new int[0];
        uploadedGrid=LightGrid.EMPTY;
        texture = width = height = count = 0;
    }
}
