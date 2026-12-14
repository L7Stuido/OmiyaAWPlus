package jp.omiyalab.trainlighting;

import org.joml.Matrix4f;
import org.joml.Vector3f;
import java.util.Arrays;
import java.util.Comparator;
import java.util.concurrent.CancellationException;

/** Optional near-field diffuse charts in the unused second-transmission words of an area map. */
final class FixedSurfaceMap {
    private static final int WIDTH=384, HEIGHT=84, RATE=32, MAGIC=0xa5310000;
    private record Plane(int axis,int u,int v,float depth,float startU,float startV,double score) {}

    static void bake(FixedLampBake.Snapshot scene,int[] pixels,float cone,float scale) {
        if (scene.hulls().isEmpty() || scene.lensRadius()==0) return;
        var best=new Plane[6];
        for (var hull:scene.hulls()) {
            var toLamp=hull.toGrid().invertAffine(new Matrix4f()).mul(hull.volume().blockToGrid);
            for (var panel:hull.volume().lightPanels) {
                var lo=new Vector3f(); var hi=new Vector3f();
                toLamp.transformAab(panel.lo(),panel.hi(),lo,hi);
                var span=new Vector3f(hi).sub(lo);
                int axis=span.minComponent();
                if (span.get(axis)>.0005f) continue;
                float depth=(lo.get(axis)+hi.get(axis))*.5f;
                if (Math.abs(depth)<.01f || Math.abs(depth)>=scene.radius()+scene.lensRadius()) continue;
                int u=(axis+1)%3,v=(axis+2)%3;
                if(span.get(v)>span.get(u)) { int swap=u;u=v;v=swap; }
                float startU=start(lo.get(u),hi.get(u),WIDTH),startV=start(lo.get(v),hi.get(v),HEIGHT);
                float nearU=Math.max(lo.get(u),Math.max(0,-hi.get(u)));
                float nearV=Math.max(lo.get(v),Math.max(0,-hi.get(v)));
                double score=panel.area()/(1+depth*depth+nearU*nearU+nearV*nearV);
                int side=2*axis+(depth>0 ? 1 : 0);
                if(best[side]==null || score>best[side].score)
                    best[side]=new Plane(axis,u,v,depth,startU,startV,score);
            }
        }
        var planes=Arrays.stream(best).filter(java.util.Objects::nonNull)
                .sorted(Comparator.comparingDouble(Plane::score).reversed()).limit(3).toList();
        var p=new Vector3f(); var ray=new Vector3f();
        for(int chart=0;chart<planes.size();chart++) {
            var plane=planes.get(chart);
            int side=2*plane.axis+(plane.depth>0 ? 1 : 0),head=4*side;
            if(!free(pixels,head)||!free(pixels,head+1)||!free(pixels,head+2)||!free(pixels,head+3)) continue;
            pixels[4*head+3]=MAGIC|(chart<<4)|plane.u;
            pixels[4*(head+1)+3]=Float.floatToRawIntBits(plane.depth);
            pixels[4*(head+2)+3]=Float.floatToRawIntBits(plane.startU);
            pixels[4*(head+3)+3]=Float.floatToRawIntBits(plane.startV);
            p.setComponent(plane.axis,plane.depth);
            for(int y=0;y<HEIGHT;y++) {
                if(Thread.currentThread().isInterrupted()) throw new CancellationException();
                p.setComponent(plane.v,plane.startV+(float)y/RATE);
                for(int x=0;x<WIDTH;x++) {
                    int at=(4+HEIGHT*chart+y)*WIDTH+x;
                    if(!free(pixels,at)) continue;
                    p.setComponent(plane.u,plane.startU+(float)x/RATE);
                    float value=irradiance(scene,pixels,p,ray,plane.axis,plane.depth>0 ? -1 : 1,cone,scale);
                    if(value>=0) pixels[4*at+3]=Integer.MIN_VALUE|Float.floatToRawIntBits(value);
                }
            }
        }
    }

    private static boolean free(int[] words,int at) { return words[4*at+1]>>>16==65535; }
    private static float start(float lo,float hi,int count) {
        float width=(count-1)/32f;
        return Math.round(32*(hi-lo<width ? (lo+hi-width)*.5f : Math.clamp(-width*.5f,lo,hi-width)))/32f;
    }
    private static float smooth(float x) {
        x=Math.clamp(x,0,1);
        return x*x*(3-2*x);
    }

    private static float irradiance(FixedLampBake.Snapshot scene,int[] words,Vector3f p,Vector3f ray,
                                    int axis,int sign,float cone,float scale) {
        float light=0, radius=scene.radius(),offset=.70710678f*scene.lensRadius();
        for(int i=0;i<4;i++) {
            var rect=scene.rectangle();
            float sx=rect!=null ? rect.sampleX(i) : i==0 ? offset : i==1 ? -offset : 0;
            float sy=rect!=null ? rect.sampleY(i) : i==2 ? offset : i==3 ? -offset : 0;
            ray.set(p).sub(sx,sy,0);
            float d=ray.length();
            if (d>=radius || d<.001f) continue;
            float incidence=-sign*ray.get(axis)/d*smooth((ray.z/d-cone)/(1-cone));
            if (incidence<=0) continue;
            int major=ray.maxComponent(),face=2*major+(ray.get(major)<0 ? 1 : 0);
            float inv=32/Math.abs(ray.get(major));
            float x=31.5f+ray.get((major+1)%3)*inv,y=31.5f+ray.get((major+2)%3)*inv;
            int x0=(int)Math.floor(x),y0=(int)Math.floor(y);
            float transmission=0;
            for(int j=0;j<4;j++) {
                int dx=j&1,dy=j>>1;
                int tex=Math.clamp(x0+dx,0,63)+64*(Math.clamp(y0+dy,0,63)+64*(face+6*i));
                float facing=sign*FixedLampBake.direction(tex,axis);
                float depth=facing<-.001f ? Math.clamp(sign*ray.get(axis)/facing,.85f*d,1.15f*d) : d;
                int at=4*tex;
                float bias=(words[at+2]>>>24)/1024f;
                if(depth>Float.intBitsToFloat(words[at])+.004f+bias/Math.max(.2f,-facing)) continue;
                int packed=words[at+1],first=packed&65535,second=packed>>>16;
                float scaled=Math.max(depth-.004f,0)*(65534f/radius);
                int tint=scaled>second && second!=65535 ? words[at+3] : scaled>first && first!=65535 ? words[at+2] : 0xffffff;
                int red=tint&255;
                if (red!=((tint>>8)&255) || red!=((tint>>16)&255)) return -1;
                transmission+=(dx==0 ? 1-(x-x0) : x-x0)*(dy==0 ? 1-(y-y0) : y-y0)*(red/255f);
            }
            float tail=1-smooth(d/radius),falloff=d/scale;
            light+=transmission*incidence*tail*tail/(1+.4f*falloff*falloff);
        }
        return .25f*light;
    }
}
