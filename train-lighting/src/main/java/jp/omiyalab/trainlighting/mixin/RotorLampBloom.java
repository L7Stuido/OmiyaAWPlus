package jp.omiyalab.trainlighting.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import com.shanhaii.dashpanels.reverser.content.RedRotorLightModule;
import com.shanhaii.dashpanels.reverser.content.client.IncandescentLamps;
import com.shanhaii.dashpanels.reverser.content.client.ModuleTransformGizmo;
import com.shanhaii.dashpanels.reverser.index.ReverserPreloadedModels.LampMaterial;
import jp.omiyalab.trainlighting.LampBloom;
import jp.omiyalab.trainlighting.RotorColumn;
import com.shanhaii.dashpanels.reverser.index.ReverserPreloadedModels;
import jp.omiyalab.trainlighting.RoundLampSettings;
import net.minecraft.client.renderer.MultiBufferSource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(value = RedRotorLightModule.class, remap = false)
abstract class RotorLampBloom {
    @Unique private static final double omiyaDefaultWidth = Math.sin(Math.toRadians(RoundLampSettings.DEFAULT_ROTOR_ANGLE * .5));

    @Unique
    private RoundLampSettings omiyaSettings() {
        return (RoundLampSettings)ModuleTransformGizmo.previewTransform((RedRotorLightModule)(Object)this);
    }

    @Redirect(method = "render", at = @At(value = "INVOKE",
            target = "Lcom/shanhaii/dashpanels/reverser/content/client/IncandescentLamps;render(Lcom/shanhaii/dashpanels/reverser/index/ReverserPreloadedModels$LampMaterial;Lcom/shanhaii/dashpanels/reverser/index/ReverserPreloadedModels$LampMaterial;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;IF)V"))
    private void drawLens(LampMaterial base, LampMaterial lens, PoseStack pose, MultiBufferSource buffers,
                          int light, float glow) {
        double brightness = omiyaSettings().omiyaLightBrightness();
        float visibleGlow = (float)Math.min(1, glow * brightness);
        double hot = Math.max(0, (visibleGlow - .5) * 2);
        int hdrLight = LampBloom.packedLight(32 * hot * hot * Math.sqrt(Math.max(1, brightness)), visibleGlow);
        if (hdrLight != 0) {
            // Keep the add-on's inset unlit core behind the single emitting lens.
            IncandescentLamps.render(base, lens, pose, buffers, light, 0);
            IncandescentLamps.draw(lens, pose, buffers, hdrLight, 1, 1, false);
        } else {
            IncandescentLamps.render(base, lens, pose, buffers, light, visibleGlow);
        }
    }

    @Redirect(method = "render", at = @At(value = "INVOKE",
            target = "Lcom/shanhaii/dashpanels/reverser/content/client/IncandescentLamps;draw(Lcom/shanhaii/dashpanels/reverser/index/ReverserPreloadedModels$LampMaterial;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;IFFZ)V"))
    private void drawBeam(LampMaterial beam, PoseStack pose, MultiBufferSource buffers, int light,
                          float glow, float tint, boolean translucent) {
        var settings = omiyaSettings();
        double angle = settings.omiyaBeamAngle();
        if (angle <= 0) return;
        int rgb = beam.model()==ReverserPreloadedModels.RED_ROTOR_BEAM ? 0xff2411 : beam.rgb();
        if (RotorColumn.submit(pose,glow*tint,settings.omiyaLightBrightness(),angle,rgb)) return;
        float alpha = (float)Math.min(1, glow * settings.omiyaLightBrightness());
        if (angle == RoundLampSettings.DEFAULT_ROTOR_ANGLE) {
            IncandescentLamps.draw(beam, pose, buffers, light, alpha, tint, translucent);
            return;
        }
        // Only widen the near-lens crossed strips. Both projected beams have their own range and cutoff.
        float width = (float)(Math.sin(Math.toRadians(angle * .5)) / omiyaDefaultWidth);
        pose.pushPose();
        try {
            pose.translate(.125f, .1875f, .125f);
            pose.scale(width, width, 1);
            pose.translate(-.125f, -.1875f, -.125f);
            IncandescentLamps.draw(beam, pose, buffers, light, alpha, tint, translucent);
        } finally {
            pose.popPose();
        }
    }
}
