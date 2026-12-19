package jp.omiyalab.trainlighting.mixin;

import moe.plushie.armourers_workshop.compat.client.renderer.AbstractRenderPipeline;
import net.irisshaders.iris.pipeline.IrisRenderingPipeline;
import net.irisshaders.iris.pipeline.WorldRenderingPhase;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = IrisRenderingPipeline.class, remap = false)
abstract class IrisWorldGlass {
    // REV consumes the block shader's window filter and reflection attachments
    // during deferred lighting. The particle pass would miss that composition.
    @Inject(method = "beginHand", at = @At("HEAD"))
    private void omiya$finishGlass(CallbackInfo ci) {
        if (!AbstractRenderPipeline.hasWorldGlass()) return;
        var pipeline = (IrisRenderingPipeline) (Object) this;
        var previous = pipeline.getPhase();
        pipeline.setPhase(WorldRenderingPhase.BLOCK_ENTITIES);
        try {
            AbstractRenderPipeline.finishWorldGlass();
        } finally {
            pipeline.setPhase(previous);
        }
    }
}
