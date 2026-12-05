package jp.omiyalab.omiyaaw.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import jp.omiyalab.omiyaaw.model.BbModelDefinition;
import jp.omiyalab.omiyaaw.skin.SkinDocument;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

public final class ModelPose {
    private ModelPose() {}

    public static void apply(PoseStack poseStack, SkinDocument document, Direction facing) {
        poseStack.translate(0.5D, 0.5D, 0.5D);
        applyFacing(poseStack, facing);
        poseStack.translate(document.offsetX(), document.offsetY(), document.offsetZ());
        if (document.rotX() != 0.0F) poseStack.mulPose(Axis.XP.rotationDegrees(document.rotX()));
        if (document.rotY() != 0.0F) poseStack.mulPose(Axis.YP.rotationDegrees(document.rotY()));
        if (document.rotZ() != 0.0F) poseStack.mulPose(Axis.ZP.rotationDegrees(document.rotZ()));
        poseStack.scale(document.scaleX(), document.scaleY(), document.scaleZ());
    }

    public static void render(SkinDocument document, Direction facing, PoseStack poseStack,
                              MultiBufferSource buffers, int light, int overlay, BbModelDefinition model) {
        poseStack.pushPose();
        apply(poseStack, document, facing);
        model.render(poseStack, buffers, light, overlay);
        poseStack.popPose();
    }

    public static AABB renderBox(net.minecraft.core.BlockPos pos, SkinDocument document) {
        double radius = document.renderRadius();
        return new AABB(pos).inflate(radius);
    }

    public static boolean inRange(net.minecraft.core.BlockPos pos, SkinDocument document, Vec3 camera) {
        double radius = document.renderRadius() + SkinDocument.VIEW_DISTANCE;
        return pos.getCenter().distanceToSqr(camera) < radius * radius;
    }

    static void applyFacing(PoseStack poseStack, Direction facing) {
        float degrees = switch (facing) {
            case EAST -> 90.0F;
            case SOUTH -> 180.0F;
            case WEST -> 270.0F;
            default -> 0.0F;
        };
        if (degrees != 0.0F) poseStack.mulPose(Axis.YP.rotationDegrees(degrees));
    }
}
