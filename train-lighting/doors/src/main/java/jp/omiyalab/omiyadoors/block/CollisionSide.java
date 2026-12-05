package jp.omiyalab.omiyadoors.block;

import java.util.Locale;
import net.minecraft.core.Direction;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/** Block-local cardinal sides, independent of the model's FACING. */
public enum CollisionSide implements StringRepresentable {
    LEGACY(null), NORTH(Direction.NORTH), EAST(Direction.EAST), SOUTH(Direction.SOUTH), WEST(Direction.WEST);

    public static final double THICKNESS = 3.0D / 16.0D;
    private static final VoxelShape CENTER_Z = Shapes.box(0, 0, 6.5D / 16, 1, 1, 9.5D / 16);
    private static final VoxelShape CENTER_X = Shapes.box(6.5D / 16, 0, 0, 9.5D / 16, 1, 1);
    private static final VoxelShape NORTH_SHAPE = Shapes.box(0, 0, 0, 1, 1, THICKNESS);
    private static final VoxelShape EAST_SHAPE = Shapes.box(1 - THICKNESS, 0, 0, 1, 1, 1);
    private static final VoxelShape SOUTH_SHAPE = Shapes.box(0, 0, 1 - THICKNESS, 1, 1, 1);
    private static final VoxelShape WEST_SHAPE = Shapes.box(0, 0, 0, THICKNESS, 1, 1);
    private final Direction direction;

    CollisionSide(Direction direction) {
        this.direction = direction;
    }

    @Override
    public String getSerializedName() {
        return name().toLowerCase(Locale.ROOT);
    }

    /** Strict parsing for network edits; missing/invalid fields must not reset a door. */
    public static CollisionSide parse(String value) {
        for (CollisionSide side : values()) {
            if (side.getSerializedName().equals(value)) return side;
        }
        throw new IllegalArgumentException("Unknown collision side: " + value);
    }

    public static CollisionSide fromDirection(Direction direction) {
        return switch (direction) {
            case NORTH -> NORTH;
            case EAST -> EAST;
            case SOUTH -> SOUTH;
            case WEST -> WEST;
            default -> throw new IllegalArgumentException("Collision sides must be horizontal");
        };
    }

    public CollisionSide rotate(Rotation rotation) {
        return direction == null ? this : fromDirection(rotation.rotation().rotate(direction));
    }

    public CollisionSide mirror(Mirror mirror) {
        return direction == null ? this : fromDirection(mirror.mirror(direction));
    }

    public CollisionSide next() {
        return values()[(ordinal() + 1) % values().length];
    }

    public VoxelShape outline(Direction modelFacing) {
        return switch (this) {
            case LEGACY -> modelFacing.getAxis() == Direction.Axis.X ? CENTER_X : CENTER_Z;
            case NORTH -> NORTH_SHAPE;
            case EAST -> EAST_SHAPE;
            case SOUTH -> SOUTH_SHAPE;
            case WEST -> WEST_SHAPE;
        };
    }
}
