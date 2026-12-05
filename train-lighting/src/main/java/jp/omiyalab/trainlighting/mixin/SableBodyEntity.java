package jp.omiyalab.trainlighting.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.PoseStack;
import dev.ryanhcode.sable.mixinhelpers.sublevel_render.vanilla.VanillaSubLevelBlockEntityRenderer;
import jp.omiyalab.trainlighting.BodyDraw;
import jp.omiyalab.trainlighting.SableDrawOwner;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderDispatcher;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(value=VanillaSubLevelBlockEntityRenderer.class,remap=false)
abstract class SableBodyEntity {
    @WrapOperation(method="renderSingleBE",at=@At(value="INVOKE",target="Lnet/minecraft/client/renderer/blockentity/BlockEntityRenderDispatcher;render(Lnet/minecraft/world/level/block/entity/BlockEntity;FLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;)V"))
    private void bodyBlock(BlockEntityRenderDispatcher renderer,BlockEntity be,float partial,PoseStack pose,MultiBufferSource buffers,Operation<Void> draw) {
        if (!BodyDraw.active()) { draw.call(renderer,be,partial,pose,buffers); return; }
        int owner=BodyDraw.owner(SableDrawOwner.at(be.getLevel(),be.getBlockPos()));
        int old=BodyDraw.submit(owner);
        try { draw.call(renderer,be,partial,pose,BodyDraw.buffers(buffers,owner)); }
        finally { BodyDraw.submit(old); }
    }
}
