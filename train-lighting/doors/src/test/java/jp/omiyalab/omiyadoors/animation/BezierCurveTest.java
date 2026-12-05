package jp.omiyalab.omiyadoors.animation;

import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Regression tests for the definition-side cubic easing math. */
class BezierCurveTest {
    @Test
    void easingClampsInputsAndApproachesTheEndpoints() {
        BezierCurve curve = BezierCurve.DEFAULT;

        // The numerical inversion intentionally uses a bounded iteration count,
        // so use a small tolerance instead of requiring bit-for-bit endpoints.
        assertEquals(0.0D, curve.apply(0.0D), 1.0E-4D);
        assertEquals(1.0D, curve.apply(1.0D), 1.0E-4D);
        assertEquals(0.0D, curve.apply(-10.0D), 1.0E-4D);
        assertEquals(1.0D, curve.apply(10.0D), 1.0E-4D);
        assertEquals(0.0D, curve.apply(Double.NaN), 1.0E-4D);
        assertEquals(0.0D, curve.apply(Double.NEGATIVE_INFINITY), 1.0E-4D);
    }

    @Test
    void presetsReplaceControlPointsAndLinearIsIdentity() {
        BezierCurve linear = new BezierCurve(CurvePreset.LINEAR, 0.3D, 4.0D, 0.7D, -4.0D);
        assertEquals(0.0D, linear.x1());
        assertEquals(0.0D, linear.y1());
        assertEquals(1.0D, linear.x2());
        assertEquals(1.0D, linear.y2());
        assertEquals(0.0D, linear.apply(0.0D));
        assertEquals(0.25D, linear.apply(0.25D));
        assertEquals(0.75D, linear.apply(0.75D));
        assertEquals(1.0D, linear.apply(1.0D));

        BezierCurve easeIn = new BezierCurve(CurvePreset.EASE_IN, 0.0D, 0.0D, 0.0D, 0.0D);
        assertEquals(0.42D, easeIn.x1());
        assertEquals(0.0D, easeIn.y1());
        assertEquals(1.0D, easeIn.x2());
        assertEquals(1.0D, easeIn.y2());
        assertTrue(easeIn.apply(0.25D) < 0.25D);

        BezierCurve easeOut = new BezierCurve(CurvePreset.EASE_OUT, 1.0D, 1.0D, 0.0D, 0.0D);
        assertEquals(0.0D, easeOut.x1());
        assertEquals(0.0D, easeOut.y1());
        assertEquals(0.58D, easeOut.x2());
        assertEquals(1.0D, easeOut.y2());
        assertTrue(easeOut.apply(0.75D) > 0.75D);
    }

    @Test
    void customCurveClampsCoordinatesButAllowsYOverUnderShoot() {
        BezierCurve curve = new BezierCurve(CurvePreset.CUSTOM, 0.1D, 99.0D, 0.9D, 99.0D);

        assertEquals(0.1D, curve.x1());
        assertEquals(4.0D, curve.y1());
        assertEquals(0.9D, curve.x2());
        assertEquals(4.0D, curve.y2());

        double midpoint = curve.apply(0.5D);
        assertTrue(midpoint > 1.0D, "custom Y control points must be able to overshoot");
        assertFalse(Double.isNaN(midpoint));
    }

    @Test
    void ordinaryPresetsRemainMonotonicAcrossTheUnitInterval() {
        for (CurvePreset preset : new CurvePreset[]{CurvePreset.EASE, CurvePreset.EASE_IN, CurvePreset.EASE_OUT}) {
            BezierCurve curve = new BezierCurve(preset, 0.2D, 0.2D, 0.8D, 0.8D);
            double previous = curve.apply(0.0D);
            for (int i = 1; i <= 100; i++) {
                double current = curve.apply(i / 100.0D);
                assertTrue(current + 1.0E-6D >= previous, preset + " must be monotonic");
                previous = current;
            }
        }
    }

    @Test
    void nbtRoundTripPreservesCustomCurve() {
        BezierCurve original = new BezierCurve(CurvePreset.CUSTOM, 0.12D, -0.75D, 0.88D, 1.75D);
        CompoundTag tag = original.save();
        BezierCurve restored = BezierCurve.load(tag);

        assertEquals(original.preset(), restored.preset());
        assertEquals(original.x1(), restored.x1());
        assertEquals(original.y1(), restored.y1());
        assertEquals(original.x2(), restored.x2());
        assertEquals(original.y2(), restored.y2());
    }

    @Test
    void malformedPresetFallsBackToEase() {
        CompoundTag tag = new CompoundTag();
        tag.putString("Preset", "future_preset");
        tag.putDouble("X1", 0.9D);
        tag.putDouble("Y1", 0.9D);
        tag.putDouble("X2", 0.1D);
        tag.putDouble("Y2", 0.1D);

        BezierCurve restored = BezierCurve.load(tag);
        assertEquals(CurvePreset.EASE, restored.preset());
        assertEquals(0.25D, restored.x1());
        assertEquals(0.10D, restored.y1());
        assertEquals(0.25D, restored.x2());
        assertEquals(1.0D, restored.y2());
    }
}
