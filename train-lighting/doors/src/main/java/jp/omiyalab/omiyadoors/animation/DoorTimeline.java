package jp.omiyalab.omiyadoors.animation;

import java.util.List;

/** Linear progress → per-segment Bezier pose, plus keyframe crossing tests. */
public final class DoorTimeline {
    private DoorTimeline() {}

    public static DoorVec3 position(DoorPart part, double progress) {
        return sample(part, progress).position();
    }

    public static DoorVec3 rotation(DoorPart part, double progress) {
        return sample(part, progress).rotation();
    }

    public static Sample sample(DoorPart part, double progress) {
        List<DoorKeyframe> keys = part.keys();
        double t = clamp01(progress);
        if (t <= keys.getFirst().at()) {
            DoorKeyframe first = keys.getFirst();
            return new Sample(first.position(), first.rotation(), 0, 0.0D);
        }
        if (t >= keys.getLast().at()) {
            DoorKeyframe last = keys.getLast();
            return new Sample(last.position(), last.rotation(), keys.size() - 2, 1.0D);
        }
        for (int i = 0; i < keys.size() - 1; i++) {
            DoorKeyframe from = keys.get(i);
            DoorKeyframe to = keys.get(i + 1);
            if (t > to.at() && i < keys.size() - 2) continue;
            double span = Math.max(1.0e-6D, to.at() - from.at());
            double local = clamp01((t - from.at()) / span);
            double eased = from.curve().apply(local);
            return new Sample(
                DoorVec3.lerp(from.position(), to.position(), eased),
                DoorVec3.lerp(from.rotation(), to.rotation(), eased),
                i, local
            );
        }
        DoorKeyframe last = keys.getLast();
        return new Sample(last.position(), last.rotation(), keys.size() - 2, 1.0D);
    }

    public static boolean departed(double previous, double current, float at) {
        if (!Double.isFinite(previous) || !Double.isFinite(current)) return false;
        if (current > previous) return previous <= at && at < current;
        if (current < previous) return current < at && at <= previous;
        return false;
    }

    public static double clamp01(double value) {
        if (!Double.isFinite(value)) return 0.0D;
        return Math.max(0.0D, Math.min(1.0D, value));
    }

    /** An authored vehicle key sounds on arrival, including the last frame.
     * Only a fresh command may sound a key at its starting pose. */
    public static boolean reached(double from, double to, float key, boolean includeStart) {
        if (to > from) return (key > from || includeStart && key == from) && key <= to;
        if (to < from) return (key < from || includeStart && key == from) && key >= to;
        return false;
    }

    public record Sample(DoorVec3 position, DoorVec3 rotation, int segment, double local) {}
}
