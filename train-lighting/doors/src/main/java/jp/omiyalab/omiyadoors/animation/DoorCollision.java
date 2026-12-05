package jp.omiyalab.omiyadoors.animation;

import java.util.List;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.joml.Vector3f;

/** Approximate collision from the parented open/close pose. */
public final class DoorCollision {
    private DoorCollision() {}

    public static VoxelShape shape(DoorDefinition definition, Direction facing, double progress) {
        if (definition == null) return fallback(facing);
        double t = DoorTimeline.clamp01(progress);
        if (t > 0.65D) return Shapes.empty();

        VoxelShape result = Shapes.empty();
        List<DoorPart> parts = definition.parts();
        for (int i = 0; i < parts.size(); i++) {
            Vector3f point = DoorTransforms.localPoint(parts, i, t, 0.0F, 0.5F, 0.0F, false);
            result = Shapes.or(result, boxAt(facing, point.x, point.y, point.z));
        }
        return result.isEmpty() ? fallback(facing) : result.optimize();
    }

    private static VoxelShape fallback(Direction facing) {
        return facing.getAxis() == Direction.Axis.X
            ? BlockBoxes.EAST_WEST
            : BlockBoxes.NORTH_SOUTH;
    }

    private static VoxelShape boxAt(Direction facing, float localX, float localY, float localZ) {
        Vector3f rotated = rotate(facing, localX, localY, localZ);
        double cx = 0.5D + rotated.x;
        double cy = rotated.y;
        double cz = 0.5D + rotated.z;
        double minX = clamp(cx - 0.12D);
        double maxX = clamp(cx + 0.12D);
        double minY = clamp(cy - 0.45D);
        double maxY = clamp(cy + 0.55D);
        double minZ = clamp(cz - 0.12D);
        double maxZ = clamp(cz + 0.12D);
        if (maxX - minX < 0.02D) maxX = minX + 0.02D;
        if (maxY - minY < 0.02D) maxY = minY + 0.02D;
        if (maxZ - minZ < 0.02D) maxZ = minZ + 0.02D;
        return Shapes.box(minX, minY, minZ, maxX, maxY, maxZ);
    }

    private static Vector3f rotate(Direction facing, float x, float y, float z) {
        return switch (facing) {
            case EAST -> new Vector3f(-z, y, x);
            case SOUTH -> new Vector3f(-x, y, -z);
            case WEST -> new Vector3f(z, y, -x);
            default -> new Vector3f(x, y, z);
        };
    }

    private static double clamp(double value) {
        return Math.max(0.0D, Math.min(1.0D, value));
    }

    private static final class BlockBoxes {
        private static final VoxelShape NORTH_SOUTH = Shapes.box(0.0D, 0.0D, 6.5D / 16.0D, 1.0D, 1.0D, 9.5D / 16.0D);
        private static final VoxelShape EAST_WEST = Shapes.box(6.5D / 16.0D, 0.0D, 0.0D, 9.5D / 16.0D, 1.0D, 1.0D);
    }
}
