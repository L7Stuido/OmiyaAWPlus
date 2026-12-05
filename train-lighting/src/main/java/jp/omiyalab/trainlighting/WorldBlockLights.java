package jp.omiyalab.trainlighting;

import java.util.List;
import java.util.TreeMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;
import org.joml.Vector4f;

/** One shadow path per world block. The six weights describe its angular distribution. */
final class WorldBlockLights {
    static final int POINT = 4;
    private static final LocalLights.Slot[] EMPTY = {};
    private final TreeMap<Long, OpticalSources.Entry> selected=new TreeMap<>();
    private final java.util.IdentityHashMap<OpticalSources.Entry,Float> weights=new java.util.IdentityHashMap<>();
    private final OpticalSources sources;
    private Vec3 camera=Vec3.ZERO;
    // Includes multi-block furniture with emitting geometry outside the placement cell.
    private static final double MODEL_MARGIN=3.;
    WorldBlockLights(OpticalSources sources) { this.sources=sources; }
    void begin(Vec3 camera) { this.camera=camera; selected.clear(); weights.clear(); }
    Iterable<OpticalSources.Entry> selected() { return selected.values(); }
    float blend(OpticalSources.Entry source) { return weights.get(source); }
    void includeWorld(double x0,double y0,double z0,double x1,double y1,double z1) {
        include(new Vector3f((float)(x0-camera.x),(float)(y0-camera.y),(float)(z0-camera.z)),
                new Vector3f((float)(x1-camera.x),(float)(y1-camera.y),(float)(z1-camera.z)));
    }

    void include(Vector3f low,Vector3f high) {
        double margin=15*.55+MODEL_MARGIN;
        if (sources.worldSections().isEmpty() || !low.isFinite() || !high.isFinite() || low.x>high.x) return;
        int x0=section(camera.x+low.x-margin), x1=section(camera.x+high.x+margin);
        int y0=section(camera.y+low.y-margin), y1=section(camera.y+high.y+margin);
        int z0=section(camera.z+low.z-margin), z1=section(camera.z+high.z+margin);
        double cells=((double)x1-x0+1)*((double)y1-y0+1)*((double)z1-z0+1);
        if (cells>sources.worldSections().size()) {
            for (long key:sources.worldSections()) {
                int x=SectionPos.x(key),y=SectionPos.y(key),z=SectionPos.z(key);
                if (x>=x0 && x<=x1 && y>=y0 && y<=y1 && z>=z0 && z<=z1) collect(x,y,z,low,high);
            }
        } else {
            for (int x=x0;x<=x1;x++) for (int y=y0;y<=y1;y++) for (int z=z0;z<=z1;z++) collect(x,y,z,low,high);
        }
    }
    private static int section(double coordinate) { return Mth.floor(coordinate)>>4; }
    private void collect(int sx,int sy,int sz,Vector3f low,Vector3f high) {
        for (var entry:sources.worldLights(sx,sy,sz)) {
            var p=entry.pos();
            double x=p.getX()+.5-camera.x,y=p.getY()+.5-camera.y,z=p.getZ()+.5-camera.z;
            double dx=Math.max(0,Math.max(low.x-x,x-high.x)),dy=Math.max(0,Math.max(low.y-y,y-high.y));
            double dz=Math.max(0,Math.max(low.z-z,z-high.z)), reach=entry.worldLightLevel()*.55+MODEL_MARGIN;
            double d2=dx*dx+dy*dy+dz*dz;
            if (d2>=reach*reach) continue;
            float t=(float)Math.clamp((reach-Math.sqrt(d2))/2.,0.,1.);
            float weight=t*t*(3f-2f*t);
            selected.putIfAbsent(p.asLong(),entry);
            weights.merge(entry,weight,Math::max);
        }
    }

    static LocalLights.Slot[] slots(BlockPos pos, Vec3 origin, List<BlockOptics.Emitter> faces) {
        double total=0, x=0, y=0, z=0, red=0, green=0, blue=0;
        int level=0;
        var positive=new Vector3f();
        var negative=new Vector3f();
        for (var face:faces) {
            int rgb=face.rgb();
            double weight=face.weight()*face.level()/15.;
            if (weight<=0) continue;
            level=Math.max(level,face.level());
            var p=face.point();
            x+=p.x*weight; y+=p.y*weight; z+=p.z*weight;
            total+=weight;
            red+=CabinField.linear(rgb>>16)*weight;
            green+=CabinField.linear(rgb>>8)*weight;
            blue+=CabinField.linear(rgb)*weight;
            var n=face.normal();
            if (n.lengthSqr()==0) {
                positive.add((float)weight,(float)weight,(float)weight);
                negative.add((float)weight,(float)weight,(float)weight);
            } else {
                positive.add(lobe(n.x,weight),lobe(n.y,weight),lobe(n.z,weight));
                negative.add(lobe(-n.x,weight),lobe(-n.y,weight),lobe(-n.z,weight));
            }
        }
        if (total<=0) return EMPTY;
        float peak=Math.max(positive.get(positive.maxComponent()),negative.get(negative.maxComponent()));
        if (peak<=.001f) return EMPTY;
        var position=new Vector4f((float)(pos.getX()-origin.x+x/total),(float)(pos.getY()-origin.y+y/total),
                (float)(pos.getZ()-origin.z+z/total),level*.55f);
        var color=new Vector4f((float)(red/total),(float)(green/total),(float)(blue/total),peak);
        var weights=new LampClearance(positive.div(peak),negative.div(peak));
        return new LocalLights.Slot[]{new LocalLights.Slot(position,color,new Vector4f(0,0,0,-1),0,true,POINT,weights)};
    }

    private static float lobe(double n,double weight) {
        n=Math.clamp(n,0.,1.);
        return (float)(n*n*(3.-2.*n)*weight);
    }
}
