package jp.omiyalab.omiyadoors.animation;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Pure-Java checks for the three-axis interpolation used by every door part. */
class DoorVec3Test {
    @Test
    void interpolationCoversAllAxes() {
        DoorVec3 from = new DoorVec3(-2.0F, 4.0F, 10.0F);
        DoorVec3 to = new DoorVec3(6.0F, -4.0F, 2.0F);

        assertEquals(from, DoorVec3.lerp(from, to, 0.0D));
        assertEquals(new DoorVec3(2.0F, 0.0F, 6.0F), DoorVec3.lerp(from, to, 0.5D));
        assertEquals(to, DoorVec3.lerp(from, to, 1.0D));
    }

    @Test
    void extrapolationAndComponentsAreBounded() {
        DoorVec3 from = new DoorVec3(1.0F, 2.0F, 3.0F);
        DoorVec3 to = new DoorVec3(2.0F, 4.0F, 6.0F);

        assertEquals(new DoorVec3(5.0F, 10.0F, 15.0F), DoorVec3.lerp(from, to, 4.0D));
        assertEquals(new DoorVec3(-2.0F, -4.0F, -6.0F), DoorVec3.lerp(from, to, -3.0D));

        DoorVec3 sanitized = new DoorVec3(Float.NaN, Float.POSITIVE_INFINITY, -Float.MAX_VALUE);
        assertEquals(0.0F, sanitized.x());
        assertEquals(0.0F, sanitized.y());
        assertTrue(Float.isFinite(sanitized.z()));
        assertEquals(-100_000.0F, sanitized.z());
    }
}
