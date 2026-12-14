package jp.omiyalab.trainlighting.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import com.shanhaii.dashpanels.reverser.content.electronic.DisplayTextureManager;
import jp.omiyalab.trainlighting.LocalLights;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.resources.ResourceLocation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyConstant;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value=DisplayTextureManager.class,remap=false)
abstract class DisplaySurface {
    // The first (cutout) quad carries its own emission. Overlaid eyes/translucent
    // quads would compete for the same depth and feed indirect lighting again.
    @ModifyConstant(method="renderTexture",constant=@Constant(intValue=15728880,ordinal=0))
    private static int markDisplay(int light) {
        return LocalLights.displaySurface() ? (4096<<16)|4352 : light;
    }

    @Inject(method="renderTexture",at=@At(value="INVOKE",ordinal=0,shift=At.Shift.AFTER,
            target="Lcom/shanhaii/dashpanels/reverser/content/electronic/DisplayTextureManager;emitQuad(Lcom/mojang/blaze3d/vertex/PoseStack;Lcom/mojang/blaze3d/vertex/VertexConsumer;FFFFFFFFII)V"),
            cancellable=true)
    private static void finishDisplay(PoseStack pose,MultiBufferSource buffers,ResourceLocation texture,
                                      float x0,float x1,float y0,float y1,float u0,float u1,float v0,float v1,
                                      boolean emissive,int light,int overlay,CallbackInfo ci) {
        if (emissive && LocalLights.displaySurface()) ci.cancel();
    }
}
