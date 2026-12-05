package moe.plushie.armourers_workshop.compat.mixin.client.other;

import com.mojang.blaze3d.platform.GlStateManager;
import moe.plushie.armourers_workshop.api.annotation.Available;
import moe.plushie.armourers_workshop.compat.client.AbstractClientHooks;
import moe.plushie.armourers_workshop.core.client.other.FloatModelProbe;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Available("[20, 26)")
@Mixin(GlStateManager.class)
public class GlStateManagerMixin {

    @Inject(method = "_drawElements", at = @At("HEAD"), remap = false)
    private static void aw2$probeCpuDraw(int mode, int count, int type, long indices, CallbackInfo ci) {
        FloatModelProbe.beforeVanillaDraw(mode, count, type, indices);
    }

    @Inject(method = "_drawElements", at = @At("RETURN"), remap = false)
    private static void aw2$drawElements(int i, int j, int k, long l, CallbackInfo ci) {
        AbstractClientHooks.drawElements();
    }
}
