package jp.omiyalab.omiyadoors.animation;

import net.minecraft.nbt.CompoundTag;

/** Monotonic-time cubic Bezier easing with optional Y overshoot. */
public record BezierCurve(CurvePreset preset, double x1, double y1, double x2, double y2) {
    public static final BezierCurve DEFAULT = new BezierCurve(CurvePreset.EASE, 0.25D, 0.10D, 0.25D, 1.0D);

    public BezierCurve {
        preset = preset == null ? CurvePreset.EASE : preset;
        x1 = unit(x1, 0.25D);
        x2 = unit(x2, 0.25D);
        y1 = ordinate(y1, 0.10D);
        y2 = ordinate(y2, 1.0D);
        switch (preset) {
            case LINEAR -> { x1 = 0.0D; y1 = 0.0D; x2 = 1.0D; y2 = 1.0D; }
            case EASE -> { x1 = 0.25D; y1 = 0.10D; x2 = 0.25D; y2 = 1.0D; }
            case EASE_IN -> { x1 = 0.42D; y1 = 0.0D; x2 = 1.0D; y2 = 1.0D; }
            case EASE_OUT -> { x1 = 0.0D; y1 = 0.0D; x2 = 0.58D; y2 = 1.0D; }
            case CUSTOM -> { }
        }
    }

    public double apply(double input) {
        double target = Math.max(0.0D, Math.min(1.0D, finite(input, 0.0D)));
        if (preset == CurvePreset.LINEAR) return target;

        double low = 0.0D;
        double high = 1.0D;
        for (int i = 0; i < 16; i++) {
            double sample = (low + high) * 0.5D;
            if (cubic(sample, 0.0D, x1, x2, 1.0D) < target) low = sample;
            else high = sample;
        }
        return cubic((low + high) * 0.5D, 0.0D, y1, y2, 1.0D);
    }

    public CompoundTag save() {
        CompoundTag tag = new CompoundTag();
        tag.putString("Preset", preset.name());
        tag.putDouble("X1", x1);
        tag.putDouble("Y1", y1);
        tag.putDouble("X2", x2);
        tag.putDouble("Y2", y2);
        return tag;
    }

    public static BezierCurve load(CompoundTag tag) {
        if (tag == null || tag.isEmpty()) return DEFAULT;
        return new BezierCurve(CurvePreset.parse(tag.getString("Preset")), tag.getDouble("X1"),
            tag.getDouble("Y1"), tag.getDouble("X2"), tag.getDouble("Y2"));
    }

    private static double cubic(double t, double p0, double p1, double p2, double p3) {
        double inverse = 1.0D - t;
        return inverse * inverse * inverse * p0
            + 3.0D * inverse * inverse * t * p1
            + 3.0D * inverse * t * t * p2
            + t * t * t * p3;
    }

    private static double unit(double value, double fallback) {
        return Math.max(0.0D, Math.min(1.0D, finite(value, fallback)));
    }

    private static double ordinate(double value, double fallback) {
        return Math.max(-4.0D, Math.min(4.0D, finite(value, fallback)));
    }

    private static double finite(double value, double fallback) {
        return Double.isFinite(value) ? value : fallback;
    }
}
