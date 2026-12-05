package jp.omiyalab.omiyadoors.animation;

import java.util.Arrays;
import net.minecraft.nbt.CompoundTag;

/** Optional custom OGG played on open or close. Empty data uses the vanilla iron door. */
public record DoorSound(String name, byte[] data, float volume, float pitch, String hash) {
    public static final DoorSound VANILLA = new DoorSound("", new byte[0], 0.8F, 1.0F);
    public static final DoorSound SILENT = new DoorSound("", new byte[0], 0.0F, 1.0F);

    public DoorSound(String name, byte[] data, float volume, float pitch) {
        this(name, data, volume, pitch, ContentHash.of(data));
    }

    public DoorSound {
        name = clean(name);
        data = data == null || data.length > SoundPayload.MAX_COMPRESSED_BYTES
            ? new byte[0] : Arrays.copyOf(data, data.length);
        if (data.length > 0 && !SoundPayload.isValid(data)) data = new byte[0];
        volume = clamp(volume, 0.0F, 2.0F, 0.8F);
        pitch = clamp(pitch, 0.5F, 2.0F, 1.0F);
        if (data.length > 0) hash = ContentHash.of(data);
        else hash = hash == null ? "" : hash.replaceAll("[^0-9a-f]", "");
        if (hash.length() != 64) hash = "";
    }

    public boolean isCustom() {
        return data.length > 0 || !hash.isEmpty();
    }

    public boolean isSilent() {
        return !isCustom() && volume <= 0.0F;
    }

    public boolean pending() {
        return data.length == 0 && !hash.isEmpty();
    }

    public DoorSound withData(byte[] value) {
        return new DoorSound(name, value, volume, pitch);
    }

    public byte[] data() {
        return Arrays.copyOf(data, data.length);
    }

    public CompoundTag save() {
        CompoundTag tag = new CompoundTag();
        tag.putString("Name", name);
        if (data.length > 0) tag.putByteArray("Data", data);
        else if (!hash.isEmpty()) tag.putString("Hash", hash);
        tag.putFloat("Volume", volume);
        tag.putFloat("Pitch", pitch);
        return tag;
    }

    public CompoundTag saveCompact() {
        CompoundTag tag = new CompoundTag();
        tag.putString("Name", name);
        if (!hash.isEmpty()) tag.putString("Hash", hash);
        else if (data.length > 0) tag.putByteArray("Data", data);
        tag.putFloat("Volume", volume);
        tag.putFloat("Pitch", pitch);
        return tag;
    }

    public static DoorSound load(CompoundTag tag) {
        if (tag == null || tag.isEmpty()) return VANILLA;
        byte[] data = tag.getByteArray("Data");
        String hash = tag.getString("Hash");
        return new DoorSound(tag.getString("Name"), data, tag.getFloat("Volume"), tag.getFloat("Pitch"),
            data.length > 0 ? ContentHash.of(data) : hash);
    }

    private static String clean(String value) {
        String result = value == null ? "" : value.replaceAll("\\p{Cntrl}", "").trim();
        return result.length() > 64 ? result.substring(0, 64) : result;
    }

    private static float clamp(float value, float min, float max, float fallback) {
        if (!Float.isFinite(value)) return fallback;
        return Math.max(min, Math.min(max, value));
    }
}
