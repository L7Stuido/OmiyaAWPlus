package jp.omiyalab.trainlighting.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.mojang.blaze3d.vertex.PoseStack;
import com.simibubi.create.content.contraptions.AbstractContraptionEntity;
import com.simibubi.create.content.contraptions.render.ContraptionEntityRenderer;
import jp.omiyalab.trainlighting.BodyDraw;
import net.minecraft.client.renderer.MultiBufferSource;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(value=ContraptionEntityRenderer.class,remap=false)
abstract class CreateBodyEntity {
    @WrapMethod(method="render(Lcom/simibubi/create/content/contraptions/AbstractContraptionEntity;FFLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;I)V")
    private void bodyEntity(AbstractContraptionEntity entity,float yaw,float partial,PoseStack pose,MultiBufferSource buffers,int light,Operation<Void> draw) {
        if (!BodyDraw.active()) { draw.call(entity,yaw,partial,pose,buffers,light); return; }
        int owner=BodyDraw.owner(entity.getUUID());
        int old=BodyDraw.submit(owner);
        try { draw.call(entity,yaw,partial,pose,BodyDraw.buffers(buffers,owner),light); }
        finally { BodyDraw.submit(old); }
    }
}
