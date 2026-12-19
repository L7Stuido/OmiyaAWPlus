package jp.omiyalab.trainlighting.vehicle;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.*;
import static jp.omiyalab.trainlighting.vehicle.SurfaceGeometry.*;
import static jp.omiyalab.trainlighting.vehicle.SurfaceWeather.*;

/** Classify surfaces once per unique rest mesh. No per-car weather textures. */
final class WeatherLayer {
    private static final ResourceLocation GRAIN=ResourceLocation.fromNamespaceAndPath(SurfaceTools.MOD,"textures/surface/grain.png");
    private static final Map<SurfaceGeometry,CompletableFuture<List<Panel>>> meshes=new WeakHashMap<>();
    record Panel(Face face,Vec3 center,Vec3 normal,int channel,float snow,float dirt) {}
    static void release() { meshes.clear(); }
    static boolean visible(SurfaceWeather weather) {
        var settings=SurfaceScreen.enabled;
        var m=weather.amounts;
        return settings[2] && (m[ROOF]+m[SurfaceWeather.LOWER]+m[EAST]+m[WEST]+m[NORTH]+m[SOUTH]>0)
                || settings[3] && m[DIRT]>0 || settings[4] && m[WET]>0;
    }

    private static boolean exposed(SurfaceGeometry geometry,Face face,Vec3 center,Vec3 normal) {
        var start=center.add(normal.scale(.002));
        var ray=normal.scale(geometry.bounds.getSize()*3+2);
        var box=new AABB(start,start.add(ray)).inflate(.0001);
        boolean[] covered={false};
        for (var region:geometry.regions) {
            if (region.root==null) continue;
            region.root.visit(box,other->{
                if (!covered[0] && other!=face && other.distance(start,ray)<=1) covered[0]=true;
            });
            if (covered[0]) return false;
        }
        return true;
    }

    static List<Panel> classify(SurfaceGeometry model) {
        List<Panel> result=new ArrayList<>();
        for (var face:model.faces) {
            int flags=face.flags();
            if ((flags&(HEAT|WIPER))!=0) continue;
            var center=face.a().add(face.b()).add(face.c()).scale(1./3);
            var n=face.normal();
            if (!exposed(model,face,center,n)) {
                n=n.scale(-1);
                if (!exposed(model,face,center,n) && (flags&(SNOW|DUST|BOGIE|SurfaceGeometry.LOWER))==0) continue;
            }
            double height=(center.y-model.bounds.minY)/Math.max(.001,model.bounds.getYsize());
            boolean low=(flags&(BOGIE|SurfaceGeometry.LOWER))!=0 || height<.28;
            int wind=Math.abs(n.x)>Math.abs(n.z)?(n.x>0?EAST:WEST):(n.z>0?SOUTH:NORTH);
            int channel=low ? SurfaceWeather.LOWER : n.y>.35 || (flags&SNOW)!=0 ? ROOF : wind;
            float snow=(flags&DRY)!=0?0:(flags&SNOW)!=0?1.6f:low?.84f:n.y>.35?(float)n.y:n.y<-.35?0:.58f;
            float dirt=(flags&DUST)!=0?1:(flags&BOGIE)!=0?.95f:low?.72f:(float)Math.max(0,.45-height);
            if ((flags&GLASS)!=0) { dirt*=.1f; snow*=.42f; }
            result.add(new Panel(face,center,n,channel,snow,dirt));
        }
        return result;
    }

    static void draw(SurfaceState state,SurfaceGeometry model,PoseStack poses,Vec3 eye,double now) {
        var panels=meshes.computeIfAbsent(model,key->CompletableFuture.supplyAsync(()->classify(key),net.minecraft.Util.backgroundExecutor())).getNow(null);
        if (panels==null || panels.isEmpty()) return;
        var settings=SurfaceScreen.enabled;
        var values=state.weather.amounts;
        float wet=settings[4]?values[WET]/10000f:0;
        float dirt=settings[3]?values[DIRT]/10000f:0;
        var mc=Minecraft.getInstance();
        var buffers=mc.renderBuffers().bufferSource();
        var type=RenderType.entityTranslucent(GRAIN);
        var buffer=buffers.getBuffer(type);
        var rotation=state.rotation();
        var inverse=rotation.copy();
        inverse.invert();
        var localEye=apply(inverse,eye);
        var transforms=new IdentityHashMap<Region,moe.plushie.armourers_workshop.core.math.OpenMatrix4f>();
        var car=state.car();
        int light=LevelRenderer.getLightColor(mc.level,BlockPos.containing(state.world(state.anchor()).add(0,1,0)));
        double range=SurfaceScreen.distance*SurfaceScreen.distance;
        for (var panel:panels) {
            var face=panel.face;
            if (panel.center.distanceToSqr(localEye)>range) continue;
            if (face.region()==model.fixed && localEye.subtract(panel.center).dot(panel.normal)<0) continue;
            float snow=settings[2]?Math.min(1,values[panel.channel]*panel.snow/10000f):0;
            float dust=dirt*panel.dirt;
            float moisture=wet*.28f;
            float amount=Math.max(snow,Math.max(dust,moisture));
            if (amount<.004f) continue;
            int color=amount==snow?0xf1f7ff:amount==dust?0x725745:0x557895;
            color|=Math.round(255*amount)<<24;
            var matrix=transforms.computeIfAbsent(face.region(),region->{
                var transform=rotation.copy();
                var movement=region.motion(car,now);
                if (movement!=null) transform.multiply(movement);
                return transform;
            });
            var a=apply(matrix,face.a());
            var n=apply(matrix,face.a().add(panel.normal)).subtract(a).normalize();
            var offset=n.scale(.00032);
            vertex(buffer,poses.last(),a.add(offset),n,face.a(),color,light);
            vertex(buffer,poses.last(),apply(matrix,face.b()).add(offset),n,face.b(),color,light);
            var c=apply(matrix,face.c()).add(offset);
            vertex(buffer,poses.last(),c,n,face.c(),color,light);
            vertex(buffer,poses.last(),c,n,face.c(),color,light);
        }
        buffers.endBatch(type);
    }

    private static void vertex(VertexConsumer buffer,PoseStack.Pose pose,Vec3 p,Vec3 n,Vec3 rest,int color,int light) {
        float u=(float)(rest.x+.43*rest.y+.72*rest.z);
        float v=(float)(rest.z+rest.y-.51*rest.x);
        SurfaceClient.point(buffer,pose,p).setColor(color).setUv(u,v)
                .setOverlay(OverlayTexture.NO_OVERLAY).setLight(light).setNormal(pose,(float)n.x,(float)n.y,(float)n.z);
    }
}
