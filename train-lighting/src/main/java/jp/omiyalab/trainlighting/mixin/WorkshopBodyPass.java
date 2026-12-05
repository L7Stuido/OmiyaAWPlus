package jp.omiyalab.trainlighting.mixin;

import jp.omiyalab.trainlighting.BodyDraw;
import jp.omiyalab.trainlighting.BodyMeshPass;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(targets="moe.plushie.armourers_workshop.core.client.other.ConcurrentRenderingPipeline$Pass",remap=false)
abstract class WorkshopBodyPass implements BodyMeshPass {
    @Unique private int omiya$body;
    // init runs on every checkout from AW's object pool.
    @Inject(method="init",at=@At("RETURN"))
    private void capture(CallbackInfo ci) { omiya$body=BodyDraw.submittedOwner(); }
    public int omiya$drawOwner() { return omiya$body; }
}
