package jp.omiyalab.omiyadoors.animation;

import net.minecraft.nbt.CompoundTag;

/** Blockbench-space vector: positions are pixels and rotations are degrees. */
public record DoorVec3(float x, float y, float z) {
    public static final DoorVec3 ZERO = new DoorVec3(0.0F, 0.0F, 0.0F);
    private static final float LIMIT = 100_000.0F;

    public DoorVec3 {
        x = finiteClamped(x);
        y = finiteClamped(y);
        z = finiteClamped(z);
    }

    public static DoorVec3 lerp(DoorVec3 from, DoorVec3 to, double progress) {
        float t = (float) Math.max(-4.0D, Math.min(4.0D, progress));
        return new DoorVec3(
            from.x + (to.x - from.x) * t,
            from.y + (to.y - from.y) * t,
            from.z + (to.z - from.z) * t
        );
    }

    public CompoundTag save() {
        CompoundTag tag = new CompoundTag();
        tag.putFloat("X", x);
        tag.putFloat("Y", y);
        tag.putFloat("Z", z);
        return tag;
    }

    public static DoorVec3 load(CompoundTag tag) {
        if (tag == null) return ZERO;
        return new DoorVec3(tag.getFloat("X"), tag.getFloat("Y"), tag.getFloat("Z"));
    }

    private static float finiteClamped(float value) {
        if (!Float.isFinite(value)) return 0.0F;
        return Math.max(-LIMIT, Math.min(LIMIT, value));
    }
}
