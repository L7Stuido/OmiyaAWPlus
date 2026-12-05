package jp.omiyalab.trainlighting.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import com.shanhaii.dashpanels.reverser.content.client.IncandescentLamps;
import jp.omiyalab.trainlighting.GaugeBacklight;
import moth.boxxed.panels.util.PreLoadedModel;
import net.minecraft.client.renderer.MultiBufferSource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

@Mixin(value = IncandescentLamps.class, remap = false)
abstract class IndicatorLensBrightness {
    @ModifyArg(method = "render(Lmoth/boxxed/panels/util/PreLoadedModel;Lmoth/boxxed/panels/util/PreLoadedModel;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;IF)V",
            index = 5, at = @At(value = "INVOKE",
            target = "Lcom/shanhaii/dashpanels/reverser/content/client/IncandescentLamps;draw(Lmoth/boxxed/panels/util/PreLoadedModel;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;IFFZ)V"))
    private static float dimPoweredLens(PreLoadedModel model, PoseStack pose, MultiBufferSource buffers,
                                       int light, float alpha, float tint, boolean translucent) {
        return GaugeBacklight.isIndicatorLens(model) && GaugeBacklight.activeOnSurface() ? tint * GaugeBacklight.indicatorTint() : tint;
    }
}
