package jp.omiyalab.trainlighting.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import jp.omiyalab.trainlighting.GaugeBacklight;
import moth.boxxed.panels.util.PreLoadedModel;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.world.inventory.InventoryMenu;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value=PreLoadedModel.class,remap=false)
abstract class GaugeModelTint {
    @Inject(method="render(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/RenderType;I)V",
            at=@At("HEAD"),cancellable=true)
    private void shadeDialLayer(PoseStack pose, RenderType type, int light, CallbackInfo callback) {
        if (light != LightTexture.FULL_BRIGHT || !GaugeBacklight.activeOnSurface()) return;
        var model = (PreLoadedModel)(Object)this;
        boolean emissive = type == RenderType.eyes(InventoryMenu.BLOCK_ATLAS);
        int tint = GaugeBacklight.tint(model,emissive);
        if (tint < 0) return;
        model.render(pose,type,GaugeBacklight.dialLight(),tint);
        callback.cancel();
    }
}
