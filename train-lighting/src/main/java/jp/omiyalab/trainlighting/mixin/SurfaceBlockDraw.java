package jp.omiyalab.trainlighting.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import jp.omiyalab.trainlighting.vehicle.SurfaceMaterial;
import jp.omiyalab.trainlighting.BodyDraw;
import org.spongepowered.asm.mixin.Mixin;
import moe.plushie.armourers_workshop.api.client.IGraphicsContext;
import moe.plushie.armourers_workshop.core.client.render.SkinnableBlockRenderer;
import moe.plushie.armourers_workshop.core.client.render.state.SkinnableRenderState;

@Mixin(value=SkinnableBlockRenderer.class,remap=false)
abstract class SurfaceBlockDraw {
    @WrapMethod(method="abi$render(Lmoe/plushie/armourers_workshop/core/client/render/state/SkinnableRenderState;IILmoe/plushie/armourers_workshop/api/client/IGraphicsContext;)V")
    private void omiya$draw(SkinnableRenderState state,int light,int overlay,IGraphicsContext context,Operation<Void> original) {
        long saved=SurfaceMaterial.submitting;
        var surface=(SurfaceMaterial.RenderState)state;
        SurfaceMaterial.submitting=surface.omiya$weather();
        int previous=BodyDraw.submit(surface.omiya$owner()!=0 ? surface.omiya$owner() : BodyDraw.submittedOwner());
        try { original.call(state,light,overlay,context); }
        finally {
            SurfaceMaterial.submitting=saved;
            BodyDraw.submit(previous);
        }
    }
}
