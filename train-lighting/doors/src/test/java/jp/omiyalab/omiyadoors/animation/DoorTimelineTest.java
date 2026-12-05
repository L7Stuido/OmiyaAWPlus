package jp.omiyalab.omiyadoors.animation;

import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DoorTimelineTest {
    @Test
    void threeKeysInterpolateThroughTheMiddlePose() {
        DoorPart part = new DoorPart("A", "a", -1, DoorVec3.ZERO, List.of(
            DoorKeyframe.start(DoorVec3.ZERO, DoorVec3.ZERO, new BezierCurve(CurvePreset.LINEAR, 0, 0, 1, 1)),
            new DoorKeyframe(0.5F, new DoorVec3(16, 0, 0), DoorVec3.ZERO, new BezierCurve(CurvePreset.LINEAR, 0, 0, 1, 1), DoorSound.SILENT),
            DoorKeyframe.end(new DoorVec3(16, 16, 0), DoorVec3.ZERO)
        ), "", new byte[0]);
        assertEquals(0.0F, DoorTimeline.position(part, 0.0D).x(), 1.0e-4F);
        assertEquals(16.0F, DoorTimeline.position(part, 0.5D).x(), 1.0e-3F);
        assertEquals(16.0F, DoorTimeline.position(part, 1.0D).y(), 1.0e-3F);
    }

    @Test
    void keyframeSoundFiresOnDepartureNotArrival() {
        assertTrue(DoorTimeline.departed(0.4D, 0.6D, 0.5F));
        assertTrue(DoorTimeline.departed(0.6D, 0.4D, 0.5F));
        assertTrue(DoorTimeline.departed(0.0D, 0.2D, 0.0F));
        assertFalse(DoorTimeline.departed(0.8D, 1.0D, 1.0F));
        assertTrue(DoorTimeline.departed(1.0D, 0.8D, 1.0F));
        assertFalse(DoorTimeline.departed(0.2D, 0.0D, 0.0F));
    }
}
