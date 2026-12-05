package jp.omiyalab.omiyadoors.client.render;

import com.mojang.blaze3d.platform.Lighting;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import jp.omiyalab.omiyadoors.animation.DoorDefinition;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.texture.OverlayTexture;
import org.joml.Quaternionf;

/** In-GUI live 3D viewport for the working door definition. */
public final class DoorGuiPreview {
    private DoorGuiPreview() {}

    public static void render(GuiGraphics graphics, int x, int y, int width, int height,
                              DoorDefinition definition, double progress, float yaw, float pitch) {
        graphics.fill(x, y, x + width, y + height, 0xD010141A);
        graphics.hLine(x, x + width - 1, y, 0xFF4EA1A8);
        graphics.hLine(x, x + width - 1, y + height - 1, 0xFF4EA1A8);
        graphics.vLine(x, y, y + height - 1, 0xFF4EA1A8);
        graphics.vLine(x + width - 1, y, y + height - 1, 0xFF4EA1A8);
        graphics.enableScissor(x + 1, y + 1, x + width - 1, y + height - 1);

        PoseStack pose = graphics.pose();
        pose.pushPose();
        pose.translate(x + width * 0.5F, y + height * 0.62F, 120.0F);
        float scale = Math.min(width, height) * 0.42F;
        pose.scale(scale, -scale, scale);
        pose.mulPose(new Quaternionf().rotateX((float) Math.toRadians(pitch)));
        pose.mulPose(Axis.YP.rotationDegrees(yaw));
        pose.translate(0.0F, -0.5F, 0.0F);

        Lighting.setupForEntityInInventory();
        RenderSystem.enableDepthTest();
        MultiBufferSource.BufferSource buffers = Minecraft.getInstance().renderBuffers().bufferSource();
        ConfigurableDoorRenderer.renderDefinition(
            definition, progress, pose, buffers, LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY);
        buffers.endBatch();
        RenderSystem.disableDepthTest();
        Lighting.setupFor3DItems();

        pose.popPose();
        graphics.disableScissor();
    }
}
