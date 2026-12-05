package jp.omiyalab.omiyadoors.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.List;
import java.util.HashMap;
import java.util.function.BiConsumer;
import jp.omiyalab.omiyadoors.client.lighting.DoorLighting.Mesh;
import jp.omiyalab.omiyadoors.animation.DoorDefinition;
import jp.omiyalab.omiyadoors.animation.DoorPart;
import jp.omiyalab.omiyadoors.animation.DoorTransforms;
import jp.omiyalab.omiyadoors.block.ConfigurableDoorBlock;
import jp.omiyalab.omiyadoors.block.DoorRange;
import jp.omiyalab.omiyadoors.block.ConfigurableDoorBlockEntity;
import jp.omiyalab.omiyadoors.client.DoorPreviewState;
import jp.omiyalab.omiyadoors.client.gizmo.DoorGizmo;
import jp.omiyalab.omiyadoors.client.model.BbModelDefinition;
import jp.omiyalab.omiyadoors.client.model.BbModelLoader;
import jp.omiyalab.omiyadoors.client.model.DoorGlassPass;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

/**
 * Renderer for both the built-in door and compressed Blockbench Generic models.
 * All animation values come from the client copy of the server-synced BE tag;
 * no client-side physics or redstone decision is made here.
 */
public class ConfigurableDoorRenderer implements BlockEntityRenderer<ConfigurableDoorBlockEntity> {

    public ConfigurableDoorRenderer(BlockEntityRendererProvider.Context context) {
    }

    @Override
    public int getViewDistance() {
        return DoorRange.METRES;
    }

    @Override
    public boolean shouldRenderOffScreen(ConfigurableDoorBlockEntity blockEntity) {
        return true;
    }

    @Override
    public boolean shouldRender(ConfigurableDoorBlockEntity blockEntity, Vec3 cameraPosition) {
        Level level = blockEntity.getLevel();
        if (!(level instanceof ClientLevel)) return true;
        return DoorRange.contains(cameraPosition, blockEntity.getBlockPos().getCenter());
    }

    @Override
    public void render(ConfigurableDoorBlockEntity door, float partialTick, PoseStack poseStack,
                       MultiBufferSource buffers, int packedLight, int packedOverlay) {
        DoorDefinition definition = DoorPreviewState.definitionFor(door);
        double progress = jp.omiyalab.omiyadoors.client.lighting.DoorLightingScene.drawProgress(door, partialTick);

        if (DoorPreviewState.isEditing(door)) {
            // Draw before applying the model's facing: collision sides are block-local cardinals.
            var outline = DoorPreviewState.collisionSide().outline(door.getBlockState().getValue(ConfigurableDoorBlock.FACING));
            for (var box : outline.toAabbs()) {
                LevelRenderer.renderLineBox(poseStack, buffers.getBuffer(RenderType.lines()), box,
                    0.25F, 0.9F, 1.0F, 1.0F);
            }
        }
        poseStack.pushPose();
        poseStack.translate(0.5D, 0.0D, 0.5D);
        applyFacing(poseStack, door.getBlockState());
        boolean deferGlass = DoorGlassPass.isWorldPass(door.getLevel());
        visitDefinition(definition, progress, poseStack, (mesh, pose) ->
            BbModelDefinition.draw(mesh, pose, buffers, packedLight, packedOverlay, deferGlass));
        if (DoorPreviewState.isEditing(door) && definition.animationClip().isEmpty()) {
            poseStack.mulPose(DoorTransforms.modelMatrix(definition));
            renderGizmo(definition, progress, DoorPreviewState.selectedPart(), poseStack, buffers);
        }
        poseStack.popPose();
    }

    /** Shared entry point for a future GUI viewport or an item preview. */
    public static void renderDefinition(DoorDefinition definition, double progress, PoseStack poseStack,
                                        MultiBufferSource buffers, int packedLight, int packedOverlay) {
        visitDefinition(definition,progress,poseStack,(mesh,pose) -> BbModelDefinition.draw(mesh,pose,buffers,packedLight,packedOverlay));
    }

    public static void visitDefinition(DoorDefinition definition, double progress, PoseStack stack,
                                       BiConsumer<Mesh,PoseStack> visitor) {
        if (definition == null) definition = DoorDefinition.DEFAULT;
        stack.pushPose();
        stack.mulPose(DoorTransforms.modelMatrix(definition));
        var model = BbModelLoader.get(definition.modelHash(), definition::modelData);
        var parts = definition.parts();
        var anchors = new HashMap<String,Matrix4f>();
        var clip = model == null ? null : model.animation(definition.animationClip());
        if (model != null) {
            stack.pushPose();
            stack.scale(1f/16,1f/16,1f/16);
            boolean attach = clip != null && parts.stream().anyMatch(DoorPart::hasAttachedModel);
            model.visitTree(stack,parts,progress,clip,attach ? (name,pose) ->
                anchors.computeIfAbsent(name,k -> new Matrix4f(pose.last().pose()).scale(16)) : null, visitor);
            stack.popPose();
        } else {
            stack.pushPose();
            DoorTransforms.apply(stack,DoorTransforms.local(parts.getFirst(),progress));
            visitor.accept(BbModelDefinition.fallbackMesh(),stack);
            stack.popPose();
        }
        for (int i=0;i<parts.size();i++) {
            DoorPart part=parts.get(i);
            if (!part.hasAttachedModel()) continue;
            var extra = BbModelLoader.get(part.attachedHash(),part::attachedModel);
            if (extra == null) continue;
            stack.pushPose();
            int ancestor=i;
            while (ancestor>=0 && !anchors.containsKey(parts.get(ancestor).modelGroup())) ancestor=parts.get(ancestor).parent();
            if (ancestor>=0) {
                stack.setIdentity();
                stack.mulPose(anchors.get(parts.get(ancestor).modelGroup()));
                applyBelow(stack,parts,i,ancestor,progress);
            } else DoorTransforms.applyChain(stack,parts,i,progress);
            stack.scale(1f/16,1f/16,1f/16);
            extra.visitTree(stack,List.of(),0,null,null,visitor);
            stack.popPose();
        }
        stack.popPose();
    }

    private static void applyBelow(PoseStack stack,List<DoorPart> parts,int i,int ancestor,double progress) {
        if (i == ancestor) return;
        var part=parts.get(i);
        applyBelow(stack,parts,part.parent(),ancestor,progress);
        DoorTransforms.apply(stack,DoorTransforms.local(part,progress));
    }

    public static void applyFacing(PoseStack poseStack, BlockState state) {
        Direction facing = state.getValue(ConfigurableDoorBlock.FACING);
        float degrees = switch (facing) {
            case EAST -> 90.0F;
            case SOUTH -> 180.0F;
            case WEST -> 270.0F;
            default -> 0.0F;
        };
        if (degrees != 0.0F) poseStack.mulPose(com.mojang.math.Axis.YP.rotationDegrees(degrees));
    }

    private static void renderGizmo(DoorDefinition definition, double progress, int selected,
                                    PoseStack stack, MultiBufferSource buffers) {
        if (selected < 0 || selected >= definition.parts().size()) return;
        List<DoorPart> parts = definition.parts();
        stack.pushPose();
        DoorTransforms.applyChainToPivot(stack, parts, selected, progress);
        VertexConsumer lines = buffers.getBuffer(RenderType.lines());
        Matrix4f pose = stack.last().pose();
        float axis = DoorGizmo.axisLength();
        boolean move = DoorPreviewState.gizmoMode() != DoorPreviewState.DoorGizmoMode.ROTATE;
        boolean spin = DoorPreviewState.gizmoMode() == DoorPreviewState.DoorGizmoMode.ROTATE;
        int hover = DoorPreviewState.hoveredAxis();
        line(lines, pose, stack.last(), 0, 0, 0, axis, 0, 0, tint(0xFFFF4040, move, hover == 0));
        line(lines, pose, stack.last(), 0, 0, 0, 0, axis, 0, tint(0xFF55FF55, move, hover == 1));
        line(lines, pose, stack.last(), 0, 0, 0, 0, 0, axis, tint(0xFF5599FF, spin || move, hover == 2));
        float ring = DoorGizmo.ringRadius();
        ring(lines, pose, stack.last(), ring, 0, tint(0xFFFF8080, spin, hover == 0));
        ring(lines, pose, stack.last(), ring, 1, tint(0xFF88FF88, spin, hover == 1));
        ring(lines, pose, stack.last(), ring, 2, tint(0xFF88AAFF, spin, hover == 2));
        // A small three-axis cross makes the pivot visible even when the axis
        // lines overlap the model surface.
        float radius = 0.055F;
        line(lines, pose, stack.last(), -radius, 0, 0, radius, 0, 0, 0xFFFFFFFF);
        line(lines, pose, stack.last(), 0, -radius, 0, 0, radius, 0, 0xFFFFFFFF);
        line(lines, pose, stack.last(), 0, 0, -radius, 0, 0, radius, 0xFFFFFFFF);
        stack.popPose();
    }

    private static int tint(int color, boolean enabled, boolean hover) {
        if (hover) return 0xFFFFFFFF;
        if (!enabled) {
            int r = (color >> 16 & 255) / 3;
            int g = (color >> 8 & 255) / 3;
            int b = (color & 255) / 3;
            return 0xFF000000 | r << 16 | g << 8 | b;
        }
        return color;
    }

    private static void line(VertexConsumer consumer, Matrix4f pose, PoseStack.Pose normal,
                             float x1, float y1, float z1, float x2, float y2, float z2, int color) {
        int r = color >> 16 & 255, g = color >> 8 & 255, b = color & 255;
        consumer.addVertex(pose, x1, y1, z1).setColor(r, g, b, 255).setNormal(normal, x2 - x1, y2 - y1, z2 - z1);
        consumer.addVertex(pose, x2, y2, z2).setColor(r, g, b, 255).setNormal(normal, x2 - x1, y2 - y1, z2 - z1);
    }

    private static void ring(VertexConsumer consumer, Matrix4f pose, PoseStack.Pose normal,
                             float radius, int axis, int color) {
        int steps = 24;
        for (int i = 0; i < steps; i++) {
            float a0 = (float) (Math.PI * 2.0D * i / steps);
            float a1 = (float) (Math.PI * 2.0D * (i + 1) / steps);
            float[] p0 = ringPoint(radius, axis, a0);
            float[] p1 = ringPoint(radius, axis, a1);
            line(consumer, pose, normal, p0[0], p0[1], p0[2], p1[0], p1[1], p1[2], color);
        }
    }

    private static float[] ringPoint(float radius, int axis, float angle) {
        float c = (float) Math.cos(angle) * radius;
        float s = (float) Math.sin(angle) * radius;
        return switch (axis) {
            case 0 -> new float[] {0, c, s};
            case 1 -> new float[] {c, 0, s};
            default -> new float[] {c, s, 0};
        };
    }
}
