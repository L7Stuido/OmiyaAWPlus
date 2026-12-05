package jp.omiyalab.omiyaaw.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import jp.omiyalab.omiyaaw.block.PlacedModelBlock;
import jp.omiyalab.omiyaaw.block.PlacedModelBlockEntity;
import jp.omiyalab.omiyaaw.model.BbModelDefinition;
import jp.omiyalab.omiyaaw.model.BbModelLoader;
import jp.omiyalab.omiyaaw.skin.SkinDocument;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

public final class PlacedModelRenderer implements BlockEntityRenderer<PlacedModelBlockEntity> {
    public PlacedModelRenderer(BlockEntityRendererProvider.Context context) {
    }

    @Override
    public int getViewDistance() {
        return SkinDocument.VIEW_DISTANCE;
    }

    @Override
    public boolean shouldRenderOffScreen(PlacedModelBlockEntity blockEntity) {
        return true;
    }

    @Override
    public AABB getRenderBoundingBox(PlacedModelBlockEntity blockEntity) {
        return ModelPose.renderBox(blockEntity.getBlockPos(), blockEntity.document());
    }

    @Override
    public boolean shouldRender(PlacedModelBlockEntity blockEntity, Vec3 cameraPosition) {
        return ModelPose.inRange(blockEntity.getBlockPos(), blockEntity.document(), cameraPosition);
    }

    @Override
    public void render(PlacedModelBlockEntity placed, float partialTick, PoseStack poseStack,
                       MultiBufferSource buffers, int packedLight, int packedOverlay) {
        SkinDocument document = placed.document();
        if (!document.hasModel()) return;
        BbModelDefinition model = BbModelLoader.get(document.modelData());
        if (model == null) return;
        ModelPose.render(document, placed.getBlockState().getValue(PlacedModelBlock.FACING),
            poseStack, buffers, packedLight, packedOverlay, model);
    }
}
