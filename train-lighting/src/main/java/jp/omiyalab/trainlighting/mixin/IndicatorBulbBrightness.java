package jp.omiyalab.trainlighting.mixin;

import jp.omiyalab.trainlighting.GaugeBacklight;
import moth.boxxed.panels.content.modules.IndicatorBulbModule;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArgs;
import org.spongepowered.asm.mixin.injection.invoke.arg.Args;

@Mixin(value = IndicatorBulbModule.class, remap = false)
abstract class IndicatorBulbBrightness {
    @Shadow public boolean lit;

    @ModifyArgs(method = "render", at = @At(value = "INVOKE",
            target = "Lmoth/boxxed/panels/util/PreLoadedModel;render(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/RenderType;II)V"))
    private void shadePoweredBulb(Args args) {
        if (lit && GaugeBacklight.activeOnSurface()) {
            args.set(2, GaugeBacklight.dialLight());
            args.set(3, GaugeBacklight.indicatorColor(args.get(3)));
        }
    }
}
