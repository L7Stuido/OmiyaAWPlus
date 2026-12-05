package jp.omiyalab.omiyadoors.animation;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/** Shared parent-chain pose math used by the renderer, gizmo and GUI preview. */
public final class DoorTransforms {
    private DoorTransforms() {}

    public record Pose(DoorVec3 pivot, DoorVec3 position, DoorVec3 rotation) {}

    public static DoorVec3 rotate(DoorVec3 point, DoorVec3 euler) {
        if (point == null) return DoorVec3.ZERO;
        if (euler == null) return point;
        Vector3f value = new Vector3f(point.x(), point.y(), point.z());
        if (euler.x() != 0.0F) value.rotateX((float) Math.toRadians(euler.x()));
        if (euler.y() != 0.0F) value.rotateY((float) Math.toRadians(euler.y()));
        if (euler.z() != 0.0F) value.rotateZ((float) Math.toRadians(euler.z()));
        return new DoorVec3(value.x, value.y, value.z);
    }

    /** Door-local transform around the model origin; rotation follows the existing door XYZ convention. */
    public static Matrix4f modelMatrix(DoorDefinition definition) {
        Matrix4f result = new Matrix4f();
        mul(result, new Pose(DoorVec3.ZERO, definition.modelOffset(), definition.modelRotation()), false);
        return result;
    }

    public static Pose local(DoorPart part, double progress) {
        DoorTimeline.Sample sample = DoorTimeline.sample(part, progress);
        return new Pose(part.pivot(), sample.position(), sample.rotation());
    }

    public static void apply(PoseStack poseStack, Pose pose) {
        apply(poseStack, pose, false, 16.0D);
    }

    /** Apply a part pose in Blockbench pixel units (after the model has been scaled). */
    public static void applyPixels(PoseStack poseStack, Pose pose) {
        apply(poseStack, pose, false, 1.0D);
    }

    public static void applyToPivot(PoseStack poseStack, Pose pose) {
        apply(poseStack, pose, true);
    }

    public static void applyChain(PoseStack poseStack, List<DoorPart> parts, int index, double progress) {
        applyChain(poseStack, parts, index, progress, false, new HashSet<>());
    }

    public static void applyChainToPivot(PoseStack poseStack, List<DoorPart> parts, int index, double progress) {
        applyChain(poseStack, parts, index, progress, true, new HashSet<>());
    }

    public static Matrix4f matrix(List<DoorPart> parts, int index, double progress, boolean stayAtPivot) {
        Matrix4f result = new Matrix4f();
        applyChain(result, parts, index, progress, stayAtPivot, new HashSet<>());
        return result;
    }

    public static Vector3f localPoint(List<DoorPart> parts, int index, double progress, float x, float y, float z,
                                      boolean stayAtPivot) {
        Vector3f point = new Vector3f(x, y, z);
        matrix(parts, index, progress, stayAtPivot).transformPosition(point);
        return point;
    }

    public static int depth(List<DoorPart> parts, int index) {
        int depth = 0;
        int parent = parts.get(index).parent();
        while (parent >= 0 && parent < index && depth < DoorDefinition.MAX_PARTS) {
            depth++;
            parent = parts.get(parent).parent();
        }
        return depth;
    }

    private static void apply(PoseStack poseStack, Pose pose, boolean stayAtPivot) {
        apply(poseStack, pose, stayAtPivot, 16.0D);
    }

    private static void apply(PoseStack poseStack, Pose pose, boolean stayAtPivot, double units) {
        if (pose == null) return;
        DoorVec3 pivot = pose.pivot();
        DoorVec3 position = pose.position();
        DoorVec3 rotation = pose.rotation();
        poseStack.translate(position.x() / units, position.y() / units, position.z() / units);
        poseStack.translate(pivot.x() / units, pivot.y() / units, pivot.z() / units);
        if (rotation.x() != 0.0F) poseStack.mulPose(Axis.XP.rotationDegrees(rotation.x()));
        if (rotation.y() != 0.0F) poseStack.mulPose(Axis.YP.rotationDegrees(rotation.y()));
        if (rotation.z() != 0.0F) poseStack.mulPose(Axis.ZP.rotationDegrees(rotation.z()));
        if (!stayAtPivot) {
            poseStack.translate(-pivot.x() / units, -pivot.y() / units, -pivot.z() / units);
        }
    }

    private static void applyChain(PoseStack poseStack, List<DoorPart> parts, int index, double progress,
                                   boolean stayAtPivot, Set<Integer> visiting) {
        if (index < 0 || index >= parts.size() || !visiting.add(index)) return;
        int parent = parts.get(index).parent();
        if (parent >= 0 && parent < parts.size()) {
            applyChain(poseStack, parts, parent, progress, false, visiting);
        }
        apply(poseStack, local(parts.get(index), progress), stayAtPivot);
        visiting.remove(index);
    }

    private static void mul(Matrix4f target, Pose pose, boolean stayAtPivot) {
        DoorVec3 pivot = pose.pivot();
        DoorVec3 position = pose.position();
        DoorVec3 rotation = pose.rotation();
        target.translate(position.x() / 16.0F, position.y() / 16.0F, position.z() / 16.0F);
        target.translate(pivot.x() / 16.0F, pivot.y() / 16.0F, pivot.z() / 16.0F);
        if (rotation.x() != 0.0F) target.rotateX((float) Math.toRadians(rotation.x()));
        if (rotation.y() != 0.0F) target.rotateY((float) Math.toRadians(rotation.y()));
        if (rotation.z() != 0.0F) target.rotateZ((float) Math.toRadians(rotation.z()));
        if (!stayAtPivot) {
            target.translate(-pivot.x() / 16.0F, -pivot.y() / 16.0F, -pivot.z() / 16.0F);
        }
    }

    private static void applyChain(Matrix4f target, List<DoorPart> parts, int index, double progress,
                                   boolean stayAtPivot, Set<Integer> visiting) {
        if (index < 0 || index >= parts.size() || !visiting.add(index)) return;
        int parent = parts.get(index).parent();
        if (parent >= 0 && parent < parts.size()) {
            applyChain(target, parts, parent, progress, false, visiting);
        }
        mul(target, local(parts.get(index), progress), stayAtPivot);
        visiting.remove(index);
    }
}
