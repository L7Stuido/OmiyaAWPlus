package jp.omiyalab.trainlighting;

import com.mojang.logging.LogUtils;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import net.minecraft.core.SectionPos;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;
import static org.lwjgl.opengl.GL11.*;
import static org.lwjgl.opengl.GL12.*;

/**
 * Camera-centred ring of world-aligned sections. Each section has a one-voxel border
 * for hardware trilinear filtering. Only immutable lamp snapshots enter the workers.
 * The two RGB volumes share the tail of the cabin texture (no extra Iris sampler).
 */
final class WorldLightField implements AutoCloseable {
    private static final int SIDE=18, XZ=8, Y=4, COUNT=XZ*XZ*Y;
    static final int WIDTH=SIDE*XZ, HEIGHT=SIDE*Y, DEPTH=2*SIDE*XZ;
    private static final int BYTES=SIDE*SIDE*SIDE*3;
    private static final byte[] BLACK=new byte[BYTES*2];

    private record Lamp(float x,float y,float z,LocalLights.Slot slot) {}
    private static final class Tile {
        long section=Long.MIN_VALUE;
        List<Lamp> lamps=List.of();
        Future<byte[]> task;
        byte[] pixels=BLACK;
        byte[] uploaded;
        boolean dirty;
    }
    private final Tile[] tiles=new Tile[COUNT];
    private final ThreadPoolExecutor workers=new ThreadPoolExecutor(2,2,10,TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(8), task -> {
                Thread thread=new Thread(task,"Omiya world light field");
                thread.setDaemon(true);
                return thread;
            });
    private long lastTick=Long.MIN_VALUE;
    private int sx,sy,sz;
    private boolean enabled;

    WorldLightField() {
        Arrays.setAll(tiles,i->new Tile());
        workers.allowCoreThreadTimeOut(true);
    }

    private static int index(int x,int y,int z) {
        return (x&7)+XZ*((y&3)+Y*(z&7));
    }

    Vector3f camera(Vec3 eye) {
        if (!enabled) return new Vector3f(-1);
        return new Vector3f((float)(eye.x-128*Math.floor(eye.x/128)),
                (float)(eye.y-64*Math.floor(eye.y/64)),(float)(eye.z-128*Math.floor(eye.z/128)));
    }

    boolean active() { return enabled; }

    void update(OpticalSources sources,Vec3 eye,long tick,boolean requested) {
        if (!requested || sources.worldSections().isEmpty()) {
            if (enabled) close();
            return;
        }
        enabled=true;
        int x=Mth.floor(eye.x)>>4, y=Mth.floor(eye.y)>>4, z=Mth.floor(eye.z)>>4;
        if (tick!=lastTick || x!=sx || y!=sy || z!=sz) {
            sx=x; sy=y; sz=z;
            lastTick=tick;
            collect(sources);
        }
        for (var tile:tiles) {
            if (tile.task==null || !tile.task.isDone()) continue;
            try {
                tile.pixels=tile.task.get();
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return;
            } catch (ExecutionException ex) {
                LogUtils.getLogger().warn("World light bake failed for {}",tile.section,ex.getCause());
                tile.pixels=BLACK;
            }
            tile.task=null;
        }
        // Nearest sections first. A moving train never owns or cancels this work.
        for (int r=0;r<=4;r++) {
            for (int dz=-r;dz<=Math.min(3,r);dz++) for (int dy=-Math.min(2,r);dy<=Math.min(1,r);dy++)
                for (int dx=-r;dx<=Math.min(3,r);dx++) {
                    if (Math.max(Math.abs(dx),Math.max(Math.abs(dy),Math.abs(dz)))!=r) continue;
                    var tile=tiles[index(x+dx,y+dy,z+dz)];
                    if (!tile.dirty || tile.task!=null) continue;
                    if (workers.getQueue().remainingCapacity()==0) return;
                    var snapshot=tile.lamps;
                    tile.task=workers.submit(()->bake(snapshot));
                    tile.dirty=false;
                }
        }
    }

    @SuppressWarnings("unchecked")
    private void collect(OpticalSources sources) {
        var lists=(List<Lamp>[])new List<?>[COUNT];
        for (int z=sz-5;z<=sz+4;z++) for (int y=sy-3;y<=sy+2;y++) for (int x=sx-5;x<=sx+4;x++) {
            var entries=sources.worldLights(x,y,z);
            if (entries.isEmpty()) continue;
            var origin=new Vec3(x*16,y*16,z*16);
            for (var entry:entries) for (var lamp:entry.worldSlots(origin)) {
                var p=lamp.position();
                for (int tz=Math.max(sz-4,z-1);tz<=Math.min(sz+3,z+1);tz++)
                    for (int ty=Math.max(sy-2,y-1);ty<=Math.min(sy+1,y+1);ty++)
                        for (int tx=Math.max(sx-4,x-1);tx<=Math.min(sx+3,x+1);tx++) {
                            float px=p.x+16*(x-tx), py=p.y+16*(y-ty), pz=p.z+16*(z-tz);
                            if (distance(px)+distance(py)+distance(pz)>=p.w*p.w) continue;
                            int i=index(tx,ty,tz);
                            if (lists[i]==null) lists[i]=new ArrayList<>();
                            lists[i].add(new Lamp(px,py,pz,lamp));
                        }
            }
        }
        for (int z=sz-4;z<sz+4;z++) for (int y=sy-2;y<sy+2;y++) for (int x=sx-4;x<sx+4;x++) {
            int i=index(x,y,z);
            var tile=tiles[i];
            long section=SectionPos.asLong(x,y,z);
            var next=lists[i]==null ? List.<Lamp>of() : lists[i];
            if (tile.section==section && tile.lamps.equals(next)) continue;
            if (tile.section!=section || next.isEmpty()) tile.pixels=BLACK;
            tile.section=section;
            tile.lamps=next;
            tile.dirty=!next.isEmpty();
            if (tile.task!=null) {
                tile.task.cancel(true);
                workers.remove((Runnable)tile.task);
                tile.task=null;
            }
        }
    }

    private static float distance(float value) {
        float d=Math.max(0,Math.abs(value-8)-8.5f);
        return d*d;
    }

    private static byte[] bake(List<Lamp> lamps) {
        // Sum radiance and its energy-weighted incident displacement, in block units.
        float[] sums=new float[SIDE*SIDE*SIDE*7];
        for (var lamp:lamps) {
            if (Thread.currentThread().isInterrupted()) return BLACK;
            var colour=lamp.slot.color();
            var pos=lamp.slot.position();
            var positive=lamp.slot.clearance().low();
            var negative=lamp.slot.clearance().high();
            float radius=pos.w;
            int x0=begin(lamp.x,radius), y0=begin(lamp.y,radius), z0=begin(lamp.z,radius);
            int x1=end(lamp.x,radius), y1=end(lamp.y,radius), z1=end(lamp.z,radius);
            for (int z=z0;z<z1;z++) for (int y=y0;y<y1;y++) for (int x=x0;x<x1;x++) {
                float dx=lamp.x-x+.5f, dy=lamp.y-y+.5f, dz=lamp.z-z+.5f;
                float d2=dx*dx+dy*dy+dz*dz;
                if (d2>=radius*radius) continue;
                float emission=d2<1e-6f ? 1 : (dx*dx*(dx>0 ? negative.x : positive.x)
                        +dy*dy*(dy>0 ? negative.y : positive.y)+dz*dz*(dz>0 ? negative.z : positive.z))/d2;
                float t=(float)Math.sqrt(d2)/radius;
                float tail=1-t*t*(3-2*t);
                float power=colour.w*emission*tail*tail/(1+.4f*d2);
                int i=7*(x+SIDE*(y+SIDE*z));
                sums[i]+=power*colour.x; sums[i+1]+=power*colour.y; sums[i+2]+=power*colour.z;
                float weight=power*(colour.x+colour.y+colour.z);
                sums[i+3]+=weight*dx; sums[i+4]+=weight*dy; sums[i+5]+=weight*dz;
                sums[i+6]+=weight;
            }
        }
        byte[] data=new byte[BYTES*2];
        for (int i=0,j=0;i<sums.length;i+=7,j+=3) {
            float scale=15/Math.max(1e-8f,sums[i+6]);
            for (int c=0;c<3;c++) {
                data[j+c]=(byte)Math.min(255,Math.round(127.5*Math.sqrt(sums[i+c])));
                data[j+c+BYTES]=(byte)Math.round(128+sums[i+3+c]*scale);
            }
        }
        return data;
    }

    private static int begin(float p,float r) { return Math.max(0,(int)Math.ceil(p+.5f-r)); }
    private static int end(float p,float r) { return Math.min(SIDE,(int)Math.floor(p+.5f+r)+1); }

    void upload(int baseZ,ByteBuffer buffer,boolean resized) {
        for (int i=0;i<COUNT;i++) {
            var tile=tiles[i];
            if (!resized && tile.uploaded==tile.pixels) continue;
            for (int layer=0;layer<2;layer++) {
                buffer.clear().put(tile.pixels,layer*BYTES,BYTES).flip();
                glTexSubImage3D(GL_TEXTURE_3D,0,i%XZ*SIDE,(i/XZ%Y)*SIDE,
                        baseZ+(i/(XZ*Y)+layer*XZ)*SIDE,SIDE,SIDE,SIDE,GL_RGB,GL_UNSIGNED_BYTE,buffer);
            }
            tile.uploaded=tile.pixels;
        }
    }

    @Override public void close() {
        enabled=false;
        lastTick=Long.MIN_VALUE;
        for (var tile:tiles) {
            if (tile.task!=null) tile.task.cancel(true);
        }
        workers.purge();
        Arrays.setAll(tiles,i->new Tile());
    }
}
