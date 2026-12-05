package jp.omiyalab.trainlighting.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import com.shanhaii.dashpanels.reverser.content.RoundLightModule;
import com.shanhaii.dashpanels.reverser.content.client.IncandescentLamps;
import com.shanhaii.dashpanels.reverser.content.client.ModuleTransformGizmo;
import com.shanhaii.dashpanels.reverser.index.ReverserPreloadedModels.LampMaterial;
import jp.omiyalab.trainlighting.LampBloom;
import jp.omiyalab.trainlighting.RoundLampSettings;
import net.minecraft.client.renderer.MultiBufferSource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(value = RoundLightModule.class, remap = false)
abstract class RoundLampBloom {
    @Redirect(method = "render", at = @At(value = "INVOKE",
            target = "Lcom/shanhaii/dashpanels/reverser/content/client/IncandescentLamps;draw(Lcom/shanhaii/dashpanels/reverser/index/ReverserPreloadedModels$LampMaterial;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;IFFZ)V"))
    private void drawLamp(LampMaterial lens, PoseStack pose, MultiBufferSource buffers, int light,
                          float glow, float tint, boolean translucent) {
        if (glow <= 0) return;
        var preview = ModuleTransformGizmo.previewTransform((RoundLightModule)(Object)this);
        double output = ((RoundLampSettings)preview).omiyaLightBrightness() * glow;
        int hdrLight = LampBloom.packedLight(12 * (output - 1), glow);
        if (hdrLight != 0) {
            IncandescentLamps.draw(lens, pose, buffers, hdrLight, 1, tint, false);
        } else {
            IncandescentLamps.draw(lens, pose, buffers, light, glow, tint, translucent);
        }
    }
}
