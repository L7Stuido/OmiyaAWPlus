package jp.omiyalab.omiyadoors.client.gizmo;

import jp.omiyalab.omiyadoors.animation.DoorDefinition;
import jp.omiyalab.omiyadoors.animation.DoorPart;
import jp.omiyalab.omiyadoors.animation.DoorTransforms;
import jp.omiyalab.omiyadoors.animation.DoorVec3;
import jp.omiyalab.omiyadoors.block.ConfigurableDoorBlock;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * Photomancy-style world gizmo: mouse ray vs axis plane, not screen-space
 * segment distance. Translate uses a plane containing the axis; rotate uses
 * the plane perpendicular to the axis through the pivot.
 */
public final class DoorGizmo {
    public enum Mode { TRANSLATE, ROTATE, PIVOT }

    public record Hit(int axis, Mode mode, Vector3f startHit, Vector3f axisDir, Vector3f origin, DoorVec3 startValue) {}

    private static final float AXIS_LENGTH = 0.85F;
    private static final float AXIS_PICK = 0.08F;
    private static final float RING_RADIUS = 0.55F;
    private static final float RING_PICK = 0.10F;
    private static final float TRANSLATE_SNAP = 0.5F;
    private static final float ROTATE_SNAP = 5.0F;

    private DoorGizmo() {}

    public static float axisLength() { return AXIS_LENGTH; }
    public static float ringRadius() { return RING_RADIUS; }

    public static Hit pick(BlockPos pos, BlockState state, DoorDefinition definition, int partIndex,
                           double progress, Mode mode, double mouseX, double mouseY) {
        AxisFrame frame = frame(pos, state, definition, partIndex, progress);
        if (frame == null) return null;
        Ray ray = screenRay(mouseX, mouseY);
        if (ray == null) return null;
        DoorPart part = definition.parts().get(partIndex);
        if (mode == Mode.ROTATE) {
            Hit best = null;
            double bestDist = RING_PICK;
            for (int axis = 0; axis < 3; axis++) {
                Vector3f dir = frame.axis(axis);
                Vector3f hit = intersectPlane(ray, frame.origin, dir);
                if (hit == null) continue;
                float radial = hit.distance(frame.origin);
                if (Math.abs(radial - RING_RADIUS) > RING_PICK) continue;
                double dist = Math.abs(radial - RING_RADIUS);
                if (dist < bestDist) {
                    bestDist = dist;
                    best = new Hit(axis, mode, hit, dir, new Vector3f(frame.origin), startValue(part, mode, true));
                }
            }
            return best;
        }
        Hit best = null;
        double bestDist = AXIS_PICK;
        for (int axis = 0; axis < 3; axis++) {
            Vector3f dir = frame.axis(axis);
            Vector3f closest = closestOnAxis(ray, frame.origin, dir, AXIS_LENGTH);
            if (closest == null) continue;
            double dist = distanceRayToPoint(ray, closest);
            if (dist < bestDist) {
                bestDist = dist;
                best = new Hit(axis, mode, closest, dir, new Vector3f(frame.origin), startValue(part, mode, true));
            }
        }
        return best;
    }

    public static DoorPart applyRayDrag(DoorPart part, Hit hit, boolean editOpen, double mouseX, double mouseY,
                                        boolean fineSnap) {
        int key = part == null ? 0 : (editOpen ? part.keys().size() - 1 : 0);
        return applyRayDrag(part, hit, key, mouseX, mouseY, fineSnap);
    }

    public static DoorPart applyRayDrag(DoorPart part, Hit hit, int keyIndex, double mouseX, double mouseY,
                                        boolean fineSnap) {
        if (part == null || hit == null) return part;
        Ray ray = screenRay(mouseX, mouseY);
        if (ray == null) return part;
        if (hit.mode == Mode.ROTATE) {
            Vector3f now = intersectPlane(ray, hit.origin, hit.axisDir);
            if (now == null) return part;
            Vector3f startRadial = new Vector3f(hit.startHit).sub(hit.origin);
            Vector3f nowRadial = new Vector3f(now).sub(hit.origin);
            if (startRadial.lengthSquared() < 1.0e-8F || nowRadial.lengthSquared() < 1.0e-8F) return part;
            startRadial.normalize();
            nowRadial.normalize();
            Vector3f cross = new Vector3f(startRadial).cross(nowRadial);
            float angle = (float) Math.toDegrees(Math.atan2(hit.axisDir.dot(cross), startRadial.dot(nowRadial)));
            float snap = fineSnap ? 1.0F : ROTATE_SNAP;
            angle = Math.round(angle / snap) * snap;
            DoorVec3 updated = offset(hit.startValue, hit.axis, angle);
            return part.withKey(keyIndex, part.key(keyIndex).withRotation(updated));
        }
        Vector3f planeNormal = planeNormalForAxis(hit.axisDir, ray.direction);
        Vector3f now = intersectPlane(ray, hit.origin, planeNormal);
        if (now == null) return part;
        float deltaBlocks = new Vector3f(now).sub(hit.startHit).dot(hit.axisDir);
        float pixels = deltaBlocks * 16.0F;
        float snap = fineSnap ? 0.25F : TRANSLATE_SNAP;
        pixels = Math.round(pixels / snap) * snap;
        DoorVec3 updated = offset(hit.startValue, hit.axis, pixels);
        return switch (hit.mode) {
            case PIVOT -> part.withPivot(updated);
            case TRANSLATE -> part.withKey(keyIndex, part.key(keyIndex).withPosition(updated));
            case ROTATE -> part;
        };
    }

    public static DoorPart applyDrag(DoorPart part, Hit hit, boolean editOpen, float pixels) {
        return applyRayDrag(part, hit, editOpen, 0, 0, false);
    }

    public static float dragPixels(Hit hit, BlockPos pos, BlockState state, DoorDefinition definition,
                                   int partIndex, double progress, double dx, double dy) {
        return 0.0F;
    }

    public static AxisFrame frame(BlockPos pos, BlockState state, DoorDefinition definition, int partIndex,
                                  double progress) {
        if (definition == null || partIndex < 0 || partIndex >= definition.parts().size()) return null;
        Matrix4f local = DoorTransforms.matrix(definition.parts(), partIndex, progress, true);
        Matrix4f world = new Matrix4f();
        world.translate(pos.getX() + 0.5F, pos.getY(), pos.getZ() + 0.5F);
        world.rotateY((float) Math.toRadians(facingDegrees(state)));
        world.mul(DoorTransforms.modelMatrix(definition)).mul(local);
        Vector3f origin = world.transformPosition(new Vector3f());
        Vector3f x = world.transformDirection(new Vector3f(1, 0, 0)).normalize();
        Vector3f y = world.transformDirection(new Vector3f(0, 1, 0)).normalize();
        Vector3f z = world.transformDirection(new Vector3f(0, 0, 1)).normalize();
        return new AxisFrame(origin, x, y, z);
    }

    private static float facingDegrees(BlockState state) {
        Direction facing = state.getValue(ConfigurableDoorBlock.FACING);
        return switch (facing) {
            case EAST -> 90.0F;
            case SOUTH -> 180.0F;
            case WEST -> 270.0F;
            default -> 0.0F;
        };
    }

    private static DoorVec3 startValue(DoorPart part, Mode mode, boolean editOpenIgnored) {
        return switch (mode) {
            case PIVOT -> part.pivot();
            case TRANSLATE -> part.openPosition();
            case ROTATE -> part.openRotation();
        };
    }

    public static DoorVec3 captureStart(DoorPart part, Mode mode, boolean editOpen) {
        return captureStart(part, mode, editOpen ? part.keys().size() - 1 : 0);
    }

    public static DoorVec3 captureStart(DoorPart part, Mode mode, int keyIndex) {
        return switch (mode) {
            case PIVOT -> part.pivot();
            case TRANSLATE -> part.key(keyIndex).position();
            case ROTATE -> part.key(keyIndex).rotation();
        };
    }

    public static Hit withStart(Hit hit, DoorVec3 start) {
        return new Hit(hit.axis, hit.mode, hit.startHit, hit.axisDir, hit.origin, start);
    }

    private static Ray screenRay(double mouseX, double mouseY) {
        Minecraft minecraft = Minecraft.getInstance();
        Camera camera = minecraft.gameRenderer.getMainCamera();
        Vec3 cameraPos = camera.getPosition();
        float fov = (float) Math.toRadians(minecraft.options.fov().get());
        float aspect = (float) minecraft.getWindow().getGuiScaledWidth()
            / (float) Math.max(1, minecraft.getWindow().getGuiScaledHeight());
        float ndcX = (float) ((mouseX / minecraft.getWindow().getGuiScaledWidth()) * 2.0D - 1.0D);
        float ndcY = (float) (1.0D - (mouseY / minecraft.getWindow().getGuiScaledHeight()) * 2.0D);
        float tan = (float) Math.tan(fov * 0.5D);
        Vector3f local = new Vector3f(ndcX * tan * aspect, ndcY * tan, -1.0F).normalize();
        Vector3f dir = new Quaternionf(camera.rotation()).transform(local);
        return new Ray(new Vector3f((float) cameraPos.x, (float) cameraPos.y, (float) cameraPos.z), dir);
    }

    private static Vector3f intersectPlane(Ray ray, Vector3f planePoint, Vector3f planeNormal) {
        float denom = ray.direction.dot(planeNormal);
        if (Math.abs(denom) < 1.0e-5F) return null;
        float t = new Vector3f(planePoint).sub(ray.origin).dot(planeNormal) / denom;
        if (t < 0.05F) return null;
        return new Vector3f(ray.direction).mul(t).add(ray.origin);
    }

    private static Vector3f planeNormalForAxis(Vector3f axis, Vector3f rayDir) {
        Vector3f normal = new Vector3f(rayDir).cross(axis).cross(axis);
        if (normal.lengthSquared() < 1.0e-6F) {
            normal = new Vector3f(0, 1, 0).cross(axis);
            if (normal.lengthSquared() < 1.0e-6F) normal = new Vector3f(1, 0, 0).cross(axis);
        }
        return normal.normalize();
    }

    private static Vector3f closestOnAxis(Ray ray, Vector3f origin, Vector3f dir, float length) {
        Vector3f w0 = new Vector3f(origin).sub(ray.origin);
        float a = ray.direction.dot(ray.direction);
        float b = ray.direction.dot(dir);
        float c = dir.dot(dir);
        float d = ray.direction.dot(w0);
        float e = dir.dot(w0);
        float denom = a * c - b * b;
        if (Math.abs(denom) < 1.0e-6F) return null;
        float tAxis = (a * e - b * d) / denom;
        tAxis = Mth.clamp(tAxis, 0.0F, length);
        return new Vector3f(dir).mul(tAxis).add(origin);
    }

    private static double distanceRayToPoint(Ray ray, Vector3f point) {
        Vector3f to = new Vector3f(point).sub(ray.origin);
        float t = Math.max(0.0F, to.dot(ray.direction));
        Vector3f closest = new Vector3f(ray.direction).mul(t).add(ray.origin);
        return closest.distance(point);
    }

    private static DoorVec3 offset(DoorVec3 base, int axis, float amount) {
        return switch (axis) {
            case 0 -> new DoorVec3(base.x() + amount, base.y(), base.z());
            case 1 -> new DoorVec3(base.x(), base.y() + amount, base.z());
            default -> new DoorVec3(base.x(), base.y(), base.z() + amount);
        };
    }

    private static DoorPart copy(DoorPart part, DoorVec3 pivot, DoorVec3 closedPos, DoorVec3 openPos,
                                 DoorVec3 closedRot, DoorVec3 openRot) {
        return new DoorPart(part.name(), part.modelGroup(), part.parent(), pivot, closedPos, openPos,
            closedRot, openRot, part.attachedModelName(), part.attachedModel());
    }

    private static DoorPart withPivot(DoorPart part, DoorVec3 pivot) {
        return copy(part, pivot, part.closedPosition(), part.openPosition(), part.closedRotation(), part.openRotation());
    }

    private static DoorPart withClosedPosition(DoorPart part, DoorVec3 value) {
        return copy(part, part.pivot(), value, part.openPosition(), part.closedRotation(), part.openRotation());
    }

    private static DoorPart withOpenPosition(DoorPart part, DoorVec3 value) {
        return copy(part, part.pivot(), part.closedPosition(), value, part.closedRotation(), part.openRotation());
    }

    private static DoorPart withClosedRotation(DoorPart part, DoorVec3 value) {
        return copy(part, part.pivot(), part.closedPosition(), part.openPosition(), value, part.openRotation());
    }

    private static DoorPart withOpenRotation(DoorPart part, DoorVec3 value) {
        return copy(part, part.pivot(), part.closedPosition(), part.openPosition(), part.closedRotation(), value);
    }

    public record AxisFrame(Vector3f origin, Vector3f x, Vector3f y, Vector3f z) {
        public Vector3f axis(int axis) {
            return switch (axis) {
                case 0 -> x;
                case 1 -> y;
                default -> z;
            };
        }

        public Vector3f axisPoint(int axis, float length) {
            Vector3f dir = axis(axis);
            return new Vector3f(origin).add(dir.x * length, dir.y * length, dir.z * length);
        }
    }

    private record Ray(Vector3f origin, Vector3f direction) {}
}
