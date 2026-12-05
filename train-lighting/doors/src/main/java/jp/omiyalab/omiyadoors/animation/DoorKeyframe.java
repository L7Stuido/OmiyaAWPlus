package jp.omiyalab.omiyadoors.animation;

import net.minecraft.nbt.CompoundTag;

/** One pose on a part timeline. The curve eases toward the next keyframe. */
public record DoorKeyframe(float at, DoorVec3 position, DoorVec3 rotation, BezierCurve curve, DoorSound sound) {
    public static final int MAX_PER_PART = 8;

    public DoorKeyframe {
        at = clampAt(at);
        position = position == null ? DoorVec3.ZERO : position;
        rotation = rotation == null ? DoorVec3.ZERO : rotation;
        curve = curve == null ? BezierCurve.DEFAULT : curve;
        sound = sound == null ? DoorSound.SILENT : sound;
    }

    public static DoorKeyframe start(DoorVec3 position, DoorVec3 rotation, BezierCurve curve) {
        return new DoorKeyframe(0.0F, position, rotation, curve, DoorSound.SILENT);
    }

    public static DoorKeyframe end(DoorVec3 position, DoorVec3 rotation) {
        return new DoorKeyframe(1.0F, position, rotation, BezierCurve.DEFAULT, DoorSound.SILENT);
    }

    public DoorKeyframe withAt(float value) {
        return new DoorKeyframe(value, position, rotation, curve, sound);
    }

    public DoorKeyframe withPosition(DoorVec3 value) {
        return new DoorKeyframe(at, value, rotation, curve, sound);
    }

    public DoorKeyframe withRotation(DoorVec3 value) {
        return new DoorKeyframe(at, position, value, curve, sound);
    }

    public DoorKeyframe withCurve(BezierCurve value) {
        return new DoorKeyframe(at, position, rotation, value, sound);
    }

    public DoorKeyframe withSound(DoorSound value) {
        return new DoorKeyframe(at, position, rotation, curve, value);
    }

    public boolean hasSound() {
        return !sound.isSilent();
    }

    public CompoundTag save() {
        CompoundTag tag = new CompoundTag();
        tag.putFloat("At", at);
        tag.put("Position", position.save());
        tag.put("Rotation", rotation.save());
        tag.put("Curve", curve.save());
        if (hasSound()) tag.put("Sound", sound.save());
        return tag;
    }

    public CompoundTag saveCompact() {
        CompoundTag tag = new CompoundTag();
        tag.putFloat("At", at);
        tag.put("Position", position.save());
        tag.put("Rotation", rotation.save());
        tag.put("Curve", curve.save());
        if (hasSound()) tag.put("Sound", sound.saveCompact());
        return tag;
    }

    public static DoorKeyframe load(CompoundTag tag) {
        if (tag == null || tag.isEmpty()) {
            return start(DoorVec3.ZERO, DoorVec3.ZERO, BezierCurve.DEFAULT);
        }
        DoorSound sound = tag.contains("Sound") ? DoorSound.load(tag.getCompound("Sound")) : DoorSound.SILENT;
        return new DoorKeyframe(tag.getFloat("At"), DoorVec3.load(tag.getCompound("Position")),
            DoorVec3.load(tag.getCompound("Rotation")), BezierCurve.load(tag.getCompound("Curve")), sound);
    }

    static float clampAt(float value) {
        if (!Float.isFinite(value)) return 0.0F;
        return Math.max(0.0F, Math.min(1.0F, value));
    }
}
