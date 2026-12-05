package jp.omiyalab.omiyadoors.animation;

public enum CurvePreset {
    LINEAR,
    EASE,
    EASE_IN,
    EASE_OUT,
    CUSTOM;

    public static CurvePreset parse(String value) {
        try {
            return valueOf(value);
        } catch (RuntimeException ignored) {
            return EASE;
        }
    }
}
