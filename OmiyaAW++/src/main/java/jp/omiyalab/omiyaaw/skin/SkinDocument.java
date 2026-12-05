package jp.omiyalab.omiyaaw.skin;

import java.util.Arrays;
import jp.omiyalab.omiyaaw.animation.ModelPayload;
import net.minecraft.nbt.CompoundTag;

/** gzip `.bbmodel` payload plus placement transform, stored in BE NBT. */
public final class SkinDocument {
    public static final SkinDocument EMPTY = new SkinDocument("", new byte[0], 0, 0, 0, 0, 0, 0, 1, 1, 1);
    public static final int VIEW_DISTANCE = 256;
    private static final float OFFSET_LIMIT = 64.0F;
    private static final float SCALE_MIN = 0.01F;
    private static final float SCALE_MAX = 64.0F;

    private final String name;
    private final byte[] modelData;
    private final float offsetX;
    private final float offsetY;
    private final float offsetZ;
    private final float rotX;
    private final float rotY;
    private final float rotZ;
    private final float scaleX;
    private final float scaleY;
    private final float scaleZ;

    public SkinDocument(String name, byte[] modelData) {
        this(name, modelData, 0, 0, 0, 0, 0, 0, 1, 1, 1);
    }

    public SkinDocument(String name, byte[] modelData,
                        float offsetX, float offsetY, float offsetZ,
                        float rotX, float rotY, float rotZ,
                        float scaleX, float scaleY, float scaleZ) {
        this.name = clean(name);
        byte[] copy = modelData == null || modelData.length > ModelPayload.MAX_COMPRESSED_BYTES
            ? new byte[0] : Arrays.copyOf(modelData, modelData.length);
        if (copy.length > 0 && !ModelPayload.isValid(copy)) copy = new byte[0];
        this.modelData = copy;
        this.offsetX = clamp(offsetX, -OFFSET_LIMIT, OFFSET_LIMIT);
        this.offsetY = clamp(offsetY, -OFFSET_LIMIT, OFFSET_LIMIT);
        this.offsetZ = clamp(offsetZ, -OFFSET_LIMIT, OFFSET_LIMIT);
        this.rotX = wrapDegrees(rotX);
        this.rotY = wrapDegrees(rotY);
        this.rotZ = wrapDegrees(rotZ);
        this.scaleX = clamp(scaleX, SCALE_MIN, SCALE_MAX);
        this.scaleY = clamp(scaleY, SCALE_MIN, SCALE_MAX);
        this.scaleZ = clamp(scaleZ, SCALE_MIN, SCALE_MAX);
    }

    public SkinDocument withModel(String name, byte[] modelData) {
        return new SkinDocument(name, modelData, offsetX, offsetY, offsetZ, rotX, rotY, rotZ, scaleX, scaleY, scaleZ);
    }

    public SkinDocument withTransform(float offsetX, float offsetY, float offsetZ,
                                      float rotX, float rotY, float rotZ,
                                      float scaleX, float scaleY, float scaleZ) {
        return new SkinDocument(name, modelData, offsetX, offsetY, offsetZ, rotX, rotY, rotZ, scaleX, scaleY, scaleZ);
    }

    public String name() { return name; }
    public byte[] modelData() { return Arrays.copyOf(modelData, modelData.length); }
    public boolean hasModel() { return modelData.length > 0; }
    public float offsetX() { return offsetX; }
    public float offsetY() { return offsetY; }
    public float offsetZ() { return offsetZ; }
    public float rotX() { return rotX; }
    public float rotY() { return rotY; }
    public float rotZ() { return rotZ; }
    public float scaleX() { return scaleX; }
    public float scaleY() { return scaleY; }
    public float scaleZ() { return scaleZ; }

    public float renderRadius() {
        float scale = Math.max(Math.abs(scaleX), Math.max(Math.abs(scaleY), Math.abs(scaleZ)));
        float offset = Math.max(Math.abs(offsetX), Math.max(Math.abs(offsetY), Math.abs(offsetZ)));
        return 16.0F * scale + offset + 2.0F;
    }

    public boolean validForNetwork() {
        return name.length() <= 128 && modelData.length <= ModelPayload.MAX_COMPRESSED_BYTES
            && (modelData.length == 0 || ModelPayload.isValid(modelData));
    }

    public CompoundTag save() {
        CompoundTag tag = new CompoundTag();
        tag.putString("Name", name);
        if (hasModel()) tag.putByteArray("Model", modelData);
        tag.putFloat("OX", offsetX);
        tag.putFloat("OY", offsetY);
        tag.putFloat("OZ", offsetZ);
        tag.putFloat("RX", rotX);
        tag.putFloat("RY", rotY);
        tag.putFloat("RZ", rotZ);
        tag.putFloat("SX", scaleX);
        tag.putFloat("SY", scaleY);
        tag.putFloat("SZ", scaleZ);
        return tag;
    }

    public static SkinDocument load(CompoundTag tag) {
        if (tag == null) return EMPTY;
        float sx = tag.contains("SX") ? tag.getFloat("SX") : 1.0F;
        float sy = tag.contains("SY") ? tag.getFloat("SY") : 1.0F;
        float sz = tag.contains("SZ") ? tag.getFloat("SZ") : 1.0F;
        return new SkinDocument(tag.getString("Name"), tag.getByteArray("Model"),
            tag.getFloat("OX"), tag.getFloat("OY"), tag.getFloat("OZ"),
            tag.getFloat("RX"), tag.getFloat("RY"), tag.getFloat("RZ"),
            sx == 0 ? 1 : sx, sy == 0 ? 1 : sy, sz == 0 ? 1 : sz);
    }

    private static String clean(String value) {
        String result = value == null ? "" : value.replaceAll("\\p{Cntrl}", "").trim();
        return result.length() > 128 ? result.substring(0, 128) : result;
    }

    private static float clamp(float value, float min, float max) {
        if (!Float.isFinite(value)) return min > 0 ? 1.0F : 0.0F;
        return Math.max(min, Math.min(max, value));
    }

    private static float wrapDegrees(float value) {
        if (!Float.isFinite(value)) return 0.0F;
        float wrapped = value % 360.0F;
        if (wrapped > 180.0F) wrapped -= 360.0F;
        if (wrapped < -180.0F) wrapped += 360.0F;
        return wrapped;
    }
}
