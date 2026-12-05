package jp.omiyalab.trainlighting.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.ryanhcode.sable.sublevel.ClientSubLevel;
import dev.ryanhcode.sable.sublevel.render.dispatcher.VanillaSubLevelRenderDispatcher;
import dev.ryanhcode.sable.sublevel.render.vanilla.VanillaChunkedSubLevelRenderData;
import dev.ryanhcode.sable.sublevel.render.vanilla.VanillaSingleSubLevelRenderData;
import jp.omiyalab.trainlighting.BodyDraw;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.ShaderInstance;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import java.util.ArrayList;
import java.util.List;
import java.util.SequencedSet;

@Mixin(value=VanillaSubLevelRenderDispatcher.class,remap=false)
abstract class SableBodyTerrain {
    @Shadow @Final private SequencedSet<RenderType> singleBlockLayers;

    @WrapOperation(method="renderSectionLayer",at=@At(value="INVOKE",target="Ldev/ryanhcode/sable/sublevel/render/vanilla/VanillaChunkedSubLevelRenderData;renderChunkedSubLevel(Lnet/minecraft/client/renderer/RenderType;Lnet/minecraft/client/renderer/ShaderInstance;Lorg/joml/Matrix4f;DDD)V"))
    private void chunkOwner(VanillaChunkedSubLevelRenderData data,RenderType type,ShaderInstance shader,Matrix4f model,double x,double y,double z,Operation<Void> draw) {
        if (!BodyDraw.active()) { draw.call(data,type,shader,model,x,y,z); return; }
        int previous=BodyDraw.overrideDraw(BodyDraw.owner(data.getSubLevel().getUniqueId()));
        try { draw.call(data,type,shader,model,x,y,z); }
        finally { BodyDraw.overrideDraw(previous); }
    }

    @WrapMethod(method="renderAfterSections")
    private void singleOwners(Iterable<ClientSubLevel> levels,double x,double y,double z,Matrix4f view,Matrix4f projection,float partial,Operation<Void> draw) {
        if (!BodyDraw.active() || singleBlockLayers.isEmpty()) {
            draw.call(levels,x,y,z,view,projection,partial);
            return;
        }
        if (!BodyDraw.independent()) {
            int previous=BodyDraw.overrideDraw(1);
            try { draw.call(levels,x,y,z,view,projection,partial); }
            finally { BodyDraw.overrideDraw(previous); }
            return;
        }
        // Sable normally places every single-block body of one material in one vertex buffer.
        // Preserve its layer order and use one owner per draw only when exact IDs are requested.
        var singles=new ArrayList<ClientSubLevel>();
        for (var level:levels) if (level.getRenderData() instanceof VanillaSingleSubLevelRenderData) singles.add(level);
        var layers=List.copyOf(singleBlockLayers);
        int previous=BodyDraw.overrideDraw(0);
        try {
            for (var layer:layers) {
                for (var level:singles) {
                    singleBlockLayers.clear();
                    singleBlockLayers.add(layer);
                    BodyDraw.overrideDraw(BodyDraw.owner(level.getUniqueId()));
                    draw.call(List.of(level),x,y,z,view,projection,partial);
                }
            }
        } finally {
            singleBlockLayers.clear();
            BodyDraw.overrideDraw(previous);
        }
    }
}
