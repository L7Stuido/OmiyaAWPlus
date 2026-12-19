package jp.omiyalab.trainlighting.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import jp.omiyalab.trainlighting.vehicle.SurfaceMaterial;
import jp.omiyalab.trainlighting.BodyDraw;
import org.spongepowered.asm.mixin.Mixin;
import moe.plushie.armourers_workshop.api.client.IGraphicsContext;
import moe.plushie.armourers_workshop.core.client.render.element.SkinPartElement;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value=SkinPartElement.class,remap=false)
abstract class SurfacePartDraw {
    @Unique private long omiya$climate;
    @Unique private int omiya$owner;

    @Inject(method="newInstance(Lmoe/plushie/armourers_workshop/core/client/bake/BakedSkinPart;"
            +"Lmoe/plushie/armourers_workshop/core/client/bake/BakedSkin;Lmoe/plushie/armourers_workshop/core/skin/texture/SkinPaintScheme;"
            +"Lmoe/plushie/armourers_workshop/core/client/other/ConcurrentRenderingContext;Z)"
            +"Lmoe/plushie/armourers_workshop/core/client/render/element/SkinPartElement;",at=@At("RETURN"))
    private static void omiya$capture(CallbackInfoReturnable<SkinPartElement> cir) {
        ((SurfacePartDraw)(Object)cir.getReturnValue()).omiya$climate=SurfaceMaterial.submitting;
        ((SurfacePartDraw)(Object)cir.getReturnValue()).omiya$owner=BodyDraw.submittedOwner();
    }

    @WrapMethod(method="prepare")
    private void omiya$submit(IGraphicsContext context,Operation<Void> original) {
        long saved=SurfaceMaterial.submitting;
        SurfaceMaterial.submitting=omiya$climate;
        int previous=BodyDraw.submit(omiya$owner);
        try { original.call(context); }
        finally {
            SurfaceMaterial.submitting=saved;
            BodyDraw.submit(previous);
        }
    }
}
