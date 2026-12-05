package jp.omiyalab.omiyadoors.animation;

import org.junit.jupiter.api.Test;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DoorCollisionTest {
    @Test
    void closedDoorKeepsASolidShape() {
        VoxelShape closed = DoorCollision.shape(DoorDefinition.DEFAULT, Direction.NORTH, 0.0D);
        assertFalse(closed.isEmpty());
        assertTrue(closed.min(net.minecraft.core.Direction.Axis.Y) >= 0.0D);
    }

    @Test
    void mostlyOpenDoorLetsEntitiesThrough() {
        VoxelShape open = DoorCollision.shape(DoorDefinition.DEFAULT, Direction.NORTH, 1.0D);
        assertTrue(open.isEmpty());
        assertTrue(Shapes.empty().isEmpty());
    }

    @Test
    void slidingPartMovesCollisionOffTheClosedSlab() {
        DoorPart slider = new DoorPart("Slide", "root", -1, DoorVec3.ZERO,
            DoorVec3.ZERO, new DoorVec3(16, 0, 0), DoorVec3.ZERO, DoorVec3.ZERO);
        DoorDefinition definition = new DoorDefinition("slide", new byte[0], 20, ActivationMode.BOTH, false,
            new BezierCurve(CurvePreset.LINEAR, 0, 0, 1, 1), List.of(slider));
        VoxelShape closed = DoorCollision.shape(definition, Direction.NORTH, 0.0D);
        VoxelShape mid = DoorCollision.shape(definition, Direction.NORTH, 0.3D);
        assertFalse(closed.isEmpty());
        assertFalse(mid.isEmpty());
        assertTrue(Math.abs(closed.min(Direction.Axis.X) - mid.min(Direction.Axis.X)) > 0.01D
            || Math.abs(closed.max(Direction.Axis.X) - mid.max(Direction.Axis.X)) > 0.01D);
    }
}
