package jp.omiyalab.trainlighting;

import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.concurrent.CancellationException;
import net.minecraft.world.phys.AABB;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/** A fixed area lamp's depth and transmission in its own orthonormal frame. */
final class FixedLampBake {
    static final int SIDE=64;
    private static final int DIRECTIONS=6*SIDE*SIDE;
    private static final float[] directionTable=directions();
    static float direction(int texel,int axis) { return directionTable[3*(texel%DIRECTIONS)+axis]; }

    record Hull(ShellVolume volume,Matrix4f toGrid,LocalLights.Transform body,int renderIndex) {
        Hull(ShellVolume volume,Matrix4f toGrid) { this(volume,toGrid,null,-1); }
    }
    record Snapshot(float radius,float lensRadius,LocalLights.RectLens rectangle,List<Hull> hulls,List<DoorOcclusion.FieldPose> doors,
                    List<StainedGlass.FieldPart> glass) {
        Snapshot(float radius,float lensRadius,List<Hull> hulls,List<DoorOcclusion.FieldPose> doors,List<StainedGlass.FieldPart> glass) {
            this(radius,lensRadius,null,hulls,doors,glass);
        }
    }

    private static float[] directions() {
        float[] result=new float[3*DIRECTIONS];
        for (int face=0;face<6;face++) for (int y=0;y<SIDE;y++) for (int x=0;x<SIDE;x++) {
            int i=3*(x+SIDE*(y+SIDE*face)), major=face/2;
            float u=2f*(x+.5f)/SIDE-1, v=2f*(y+.5f)/SIDE-1;
            float invLen=(float)(1/Math.sqrt(1+u*u+v*v));
            result[i+major]=(face%2==0?1:-1)*invLen;
            result[i+(major+1)%3]=u*invLen;
            result[i+(major+2)%3]=v*invLen;
        }
        return result;
    }

    // Distances in blocks along a unit lamp-local ray. Shell/door geometry
    // lives in immutable shared objects; each worker owns its own scratch.
    static int[] bake(Snapshot scene) {
        int samples=scene.lensRadius==0 ? 1 : 4;
        int[] pixels=new int[4*samples*DIRECTIONS];
        var groupId=new IdentityHashMap<Object,Integer>();
        int[] doorGroup=new int[scene.doors.size()];
        for(int i=0;i<doorGroup.length;i++) {
            Object door=scene.doors.get(i).door();
            doorGroup[i]=groupId.computeIfAbsent(door,d->groupId.size());
        }
        var events=new Events(groupId.size());
        var origin=new Vector3f();
        var unit=new Vector3f();
        var localDir=new Vector3f();
        float offset=.70710678f*scene.lensRadius;
        int[] hullBias=new int[scene.hulls.size()];
        for(int i=0;i<hullBias.length;i++) {
            var hull=scene.hulls.get(i);
            hullBias[i]=hull.volume.receiverBias(hull.toGrid);
        }
        for(int sample=0;sample<samples;sample++) {
            if (scene.rectangle!=null) origin.set(scene.rectangle.sampleX(sample),scene.rectangle.sampleY(sample),0);
            else origin.set(sample==0?offset:sample==1?-offset:0, sample==2?offset:sample==3?-offset:0, 0);
            var hullOrigin=new Vector3f[scene.hulls.size()];
            var doorOrigin=new Vector3f[scene.doors.size()];
            var glassOrigin=new Vector3f[scene.glass.size()];
            for(int i=0;i<hullOrigin.length;i++) hullOrigin[i]=scene.hulls.get(i).toGrid.transformPosition(origin,new Vector3f());
            for(int i=0;i<doorOrigin.length;i++) doorOrigin[i]=scene.doors.get(i).toNode().transformPosition(origin,new Vector3f());
            for(int i=0;i<glassOrigin.length;i++) glassOrigin[i]=scene.glass.get(i).toBlock().transformPosition(origin,new Vector3f());
            for(int i=0;i<DIRECTIONS;i++) {
                if((i&255)==0 && Thread.currentThread().isInterrupted()) throw new CancellationException();
                events.reset();
                unit.set(directionTable[3*i],directionTable[3*i+1],directionTable[3*i+2]);
                for(int j=0;j<hullOrigin.length;j++) {
                    var hull=scene.hulls.get(j);
                    hull.toGrid.transformDirection(unit,localDir);
                    hull.volume.depthEvents(hullOrigin[j],localDir,scene.radius,hullBias[j],events);
                }
                for(int j=0;j<doorOrigin.length;j++) {
                    var door=scene.doors.get(j);
                    float length=Math.min(scene.radius,events.solid);
                    door.toNode().transformDirection(unit,localDir).mul(length);
                    door.mesh().hits(doorOrigin[j],localDir,events,doorGroup[j],length);
                }
                for(int j=0;j<glassOrigin.length;j++) {
                    var pane=scene.glass.get(j);
                    pane.toBlock().transformDirection(unit,localDir);
                    float hit=Float.POSITIVE_INFINITY;
                    for(var box:pane.boxes()) hit=Math.min(hit,entry(box,glassOrigin[j],localDir,Math.min(scene.radius,events.solid)));
                    if(Float.isFinite(hit)) events.filter(hit,pane.tint().x,pane.tint().y,pane.tint().z);
                }
                events.encode(pixels,4*(i+sample*DIRECTIONS),scene.radius);
            }
        }
        return pixels;
    }

    private static float entry(AABB box,Vector3f point,Vector3f direction,float limit) {
        double near=.002,far=limit;
        for(int axis=0;axis<3;axis++) {
            double lo=axis==0?box.minX:axis==1?box.minY:box.minZ;
            double hi=axis==0?box.maxX:axis==1?box.maxY:box.maxZ;
            float p=point.get(axis),v=direction.get(axis);
            if(Math.abs(v)<1e-12f) {
                if(p<lo || p>=hi) return Float.POSITIVE_INFINITY;
            } else {
                double a=(lo-p)/v,b=(hi-p)/v;
                near=Math.max(near,Math.min(a,b));
                far=Math.min(far,Math.max(a,b));
            }
        }
        return near<far?(float)near:Float.POSITIVE_INFINITY;
    }

    static final class Events implements java.util.function.DoubleConsumer {
        private float[] depth=new float[16],red=new float[16],green=new float[16],blue=new float[16];
        private int[] group=new int[16], order=new int[16];
        private final float[] doorMax;
        float solid,hitFraction;
        int bias;
        private int count;

        Events(int doors) { doorMax=new float[doors]; }
        void reset() { solid=Float.POSITIVE_INFINITY; bias=0; count=0; Arrays.fill(doorMax,0); }
        public void accept(double distance) { hitFraction=(float)distance; }
        void door(float distance,int alpha,int door) {
            if(distance<.002f) return;
            if(alpha==255) { stop(distance,0); return; }
            add(distance,alpha/255f,0,0,door);
        }
        void stop(float distance,int receiverBias) {
            if(distance<solid || (distance==solid && receiverBias<bias)) {
                solid=distance;
                bias=receiverBias;
            }
        }
        void filter(float distance,float r,float g,float b) { add(distance,r,g,b,-1); }
        private void add(float t,float r,float g,float b,int door) {
            if(t>=solid) return;
            if(count==depth.length) {
                int n=2*count;
                depth=Arrays.copyOf(depth,n); red=Arrays.copyOf(red,n); green=Arrays.copyOf(green,n);
                blue=Arrays.copyOf(blue,n); group=Arrays.copyOf(group,n); order=Arrays.copyOf(order,n);
            }
            depth[count]=t; red[count]=r; green[count]=g; blue[count]=b; group[count]=door;
            int i=count;
            while(i>0 && depth[order[i-1]]>t) { order[i]=order[i-1]; i--; }
            order[i]=count++;
        }
        // Two transmission distances plus a final opaque depth. Further
        // transparent layers keep their combined transmission at the second layer.
        void encode(int[] pixels,int at,float radius) {
            int first=65535,second=65535,firstTint=0xffffff,secondTint=0xffffff;
            float r=1,g=1,b=1;
            for(int j=0;j<count;j++) {
                int i=order[j];
                if(depth[i]>=solid) break;
                if(group[i]>=0) {
                    int door=group[i]; float alpha=red[i], previous=doorMax[door];
                    if(alpha<=previous) continue;
                    doorMax[door]=alpha;
                    float t=(1-alpha)/(1-previous);
                    r*=t; g*=t; b*=t;
                } else { r*=red[i]; g*=green[i]; b*=blue[i]; }
                int rgb=Math.round(r*255)|(Math.round(g*255)<<8)|(Math.round(b*255)<<16);
                int d=Math.clamp(Math.round(depth[i]/radius*65534),0,65534);
                if(first==65535 || d==first) { first=d; firstTint=rgb; }
                else if(second==65535 || d==second) { second=d; secondTint=rgb; }
                else secondTint=rgb;
            }
            pixels[at]=Float.floatToRawIntBits(solid);
            pixels[at+1]=first|(second<<16); pixels[at+2]=firstTint|(bias<<24); pixels[at+3]=secondTint;
        }
    }
}
