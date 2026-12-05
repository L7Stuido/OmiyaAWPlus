package jp.omiyalab.omiyadoors.animation;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.joml.Vector3f;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DoorTransformsTest {
    @Test
    void parentChainMovesChildWithParentTranslation() {
        DoorPart parent = new DoorPart("A", "a", -1, DoorVec3.ZERO,
            DoorVec3.ZERO, new DoorVec3(16, 0, 0), DoorVec3.ZERO, DoorVec3.ZERO);
        DoorPart child = new DoorPart("B", "b", 0, DoorVec3.ZERO,
            DoorVec3.ZERO, DoorVec3.ZERO, DoorVec3.ZERO, DoorVec3.ZERO);
        Vector3f closed = DoorTransforms.localPoint(List.of(parent, child), 1, 0.0D, 0, 0, 0, false);
        Vector3f open = DoorTransforms.localPoint(List.of(parent, child), 1, 1.0D, 0, 0, 0, false);
        assertEquals(0.0F, closed.x, 1.0e-4F);
        assertEquals(1.0F, open.x, 1.0e-4F);
    }

    @Test
    void depthFollowsParentIndexes() {
        DoorPart a = DoorPart.defaultPart();
        DoorPart b = new DoorPart("B", "b", 0, DoorVec3.ZERO, DoorVec3.ZERO, DoorVec3.ZERO, DoorVec3.ZERO, DoorVec3.ZERO);
        DoorPart c = new DoorPart("C", "c", 1, DoorVec3.ZERO, DoorVec3.ZERO, DoorVec3.ZERO, DoorVec3.ZERO, DoorVec3.ZERO);
        List<DoorPart> parts = List.of(a, b, c);
        assertEquals(0, DoorTransforms.depth(parts, 0));
        assertEquals(1, DoorTransforms.depth(parts, 1));
        assertEquals(2, DoorTransforms.depth(parts, 2));
        assertTrue(DoorTransforms.local(a, 1.0D).rotation().y() > 0.0F);
    }

    @Test
    void retargetingPivotKeepsMeshPointsFixed() {
        DoorPart original = new DoorPart("Door", "root", -1, DoorVec3.ZERO,
            DoorVec3.ZERO, DoorVec3.ZERO, DoorVec3.ZERO, new DoorVec3(0, 90, 0));
        DoorPart moved = original.withPivot(new DoorVec3(8, 0, 0));
        List<DoorPart> before = List.of(original);
        List<DoorPart> after = List.of(moved);
        Vector3f closedBefore = DoorTransforms.localPoint(before, 0, 0.0D, 16, 0, 0, false);
        Vector3f closedAfter = DoorTransforms.localPoint(after, 0, 0.0D, 16, 0, 0, false);
        Vector3f openBefore = DoorTransforms.localPoint(before, 0, 1.0D, 16, 0, 0, false);
        Vector3f openAfter = DoorTransforms.localPoint(after, 0, 1.0D, 16, 0, 0, false);
        assertEquals(closedBefore.x, closedAfter.x, 1.0e-3F);
        assertEquals(closedBefore.z, closedAfter.z, 1.0e-3F);
        assertEquals(openBefore.x, openAfter.x, 1.0e-3F);
        assertEquals(openBefore.z, openAfter.z, 1.0e-3F);
    }
}
