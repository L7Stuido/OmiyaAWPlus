package jp.omiyalab.omiyaaw.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import jp.omiyalab.omiyaaw.block.WorkshopBlock;
import jp.omiyalab.omiyaaw.block.WorkshopBlockEntity;
import jp.omiyalab.omiyaaw.model.BbModelDefinition;
import jp.omiyalab.omiyaaw.model.BbModelLoader;
import jp.omiyalab.omiyaaw.skin.SkinDocument;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

public final class WorkshopRenderer implements BlockEntityRenderer<WorkshopBlockEntity> {
    public WorkshopRenderer(BlockEntityRendererProvider.Context context) {
    }

    @Override
    public int getViewDistance() {
        return SkinDocument.VIEW_DISTANCE;
    }

    @Override
    public boolean shouldRenderOffScreen(WorkshopBlockEntity blockEntity) {
        return true;
    }

    @Override
    public AABB getRenderBoundingBox(WorkshopBlockEntity blockEntity) {
        return ModelPose.renderBox(blockEntity.getBlockPos(), blockEntity.document());
    }

    @Override
    public boolean shouldRender(WorkshopBlockEntity blockEntity, Vec3 cameraPosition) {
        return ModelPose.inRange(blockEntity.getBlockPos(), blockEntity.document(), cameraPosition);
    }

    @Override
    public void render(WorkshopBlockEntity workshop, float partialTick, PoseStack poseStack,
                       MultiBufferSource buffers, int packedLight, int packedOverlay) {
        SkinDocument document = workshop.document();
        if (!document.hasModel()) return;
        BbModelDefinition model = BbModelLoader.get(document.modelData());
        if (model == null) return;
        ModelPose.render(document, workshop.getBlockState().getValue(WorkshopBlock.FACING),
            poseStack, buffers, packedLight, packedOverlay, model);
    }
}
