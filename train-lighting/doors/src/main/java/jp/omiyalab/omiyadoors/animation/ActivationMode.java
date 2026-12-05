package jp.omiyalab.omiyadoors.animation;

public enum ActivationMode {
    RIGHT_CLICK(true, false),
    REDSTONE(false, true),
    BOTH(true, true);

    private final boolean manual;
    private final boolean redstone;

    ActivationMode(boolean manual, boolean redstone) {
        this.manual = manual;
        this.redstone = redstone;
    }

    public boolean allowsManual() {
        return manual;
    }

    public boolean usesRedstone() {
        return redstone;
    }

    public static ActivationMode parse(String value) {
        try {
            return valueOf(value);
        } catch (RuntimeException ignored) {
            return BOTH;
        }
    }
}
