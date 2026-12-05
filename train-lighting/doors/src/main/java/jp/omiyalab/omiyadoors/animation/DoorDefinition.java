package jp.omiyalab.omiyadoors.animation;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

/** Complete server-persisted definition used by the editor and renderer. */
public final class DoorDefinition {
    public static final int MAX_PARTS = 32;
    public static final int MIN_DURATION = 1;
    public static final int MAX_DURATION = 20 * 60;
    public static final DoorDefinition DEFAULT = new DoorDefinition("Built-in door", new byte[0], 20,
        ActivationMode.BOTH, false, BezierCurve.DEFAULT, List.of(DoorPart.defaultPart()),
        DoorSound.VANILLA, DoorSound.VANILLA);

    private final String modelName;
    private final byte[] modelData;
    private final int durationTicks;
    private final ActivationMode activationMode;
    private final boolean invertedRedstone;
    private final BezierCurve curve;
    private final List<DoorPart> parts;
    private final DoorSound openSound;
    private final DoorSound closeSound;

    private final String modelHash;
    private final String animationClip;
    private final DoorVec3 modelOffset;
    private final DoorVec3 modelRotation;
    public DoorVec3 modelOffset() { return modelOffset; }
    public DoorVec3 modelRotation() { return modelRotation; }
    public String animationClip() { return animationClip; }

    public DoorDefinition(String modelName, byte[] modelData, int durationTicks, ActivationMode activationMode,
                          boolean invertedRedstone, BezierCurve curve, List<DoorPart> parts) {
        this(modelName, modelData, durationTicks, activationMode, invertedRedstone, curve, parts,
            DoorSound.VANILLA, DoorSound.VANILLA, "");
    }

    public DoorDefinition(String modelName, byte[] modelData, int durationTicks, ActivationMode activationMode,
                          boolean invertedRedstone, BezierCurve curve, List<DoorPart> parts,
                          DoorSound openSound, DoorSound closeSound) {
        this(modelName, modelData, durationTicks, activationMode, invertedRedstone, curve, parts,
            openSound, closeSound, "");
    }

    public DoorDefinition(String modelName, byte[] modelData, int durationTicks, ActivationMode activationMode,
                          boolean invertedRedstone, BezierCurve curve, List<DoorPart> parts,
                          DoorSound openSound, DoorSound closeSound, String modelHash) {
        this(modelName,modelData,durationTicks,activationMode,invertedRedstone,curve,parts,openSound,closeSound,modelHash,"");
    }

    public DoorDefinition(String modelName, byte[] modelData, int durationTicks, ActivationMode activationMode,
                          boolean invertedRedstone, BezierCurve curve, List<DoorPart> parts,
                          DoorSound openSound, DoorSound closeSound, String modelHash, String animationClip) {
        this(modelName,modelData,durationTicks,activationMode,invertedRedstone,curve,parts,openSound,closeSound,
            modelHash,animationClip,DoorVec3.ZERO,DoorVec3.ZERO);
    }

    public DoorDefinition(String modelName, byte[] modelData, int durationTicks, ActivationMode activationMode,
                          boolean invertedRedstone, BezierCurve curve, List<DoorPart> parts,
                          DoorSound openSound, DoorSound closeSound, String modelHash, String animationClip,
                          DoorVec3 modelOffset, DoorVec3 modelRotation) {
        this.modelOffset = modelOffset == null ? DoorVec3.ZERO : modelOffset;
        this.modelRotation = modelRotation == null ? DoorVec3.ZERO : modelRotation;
        this.animationClip = clean(animationClip, "", 128);
        this.modelName = clean(modelName, "Built-in door", 128);
        this.modelData = modelData == null || modelData.length > ModelPayload.MAX_COMPRESSED_BYTES
            ? new byte[0] : Arrays.copyOf(modelData, modelData.length);
        this.durationTicks = Math.max(MIN_DURATION, Math.min(MAX_DURATION, durationTicks));
        this.activationMode = activationMode == null ? ActivationMode.BOTH : activationMode;
        this.invertedRedstone = invertedRedstone;
        this.curve = curve == null ? BezierCurve.DEFAULT : curve;
        this.openSound = openSound == null ? DoorSound.VANILLA : openSound;
        this.closeSound = closeSound == null ? DoorSound.VANILLA : closeSound;
        String hash = this.modelData.length > 0 ? ContentHash.of(this.modelData)
            : (modelHash == null ? "" : modelHash.replaceAll("[^0-9a-f]", ""));
        this.modelHash = this.modelData.length == 0 && hash.length() != 64 ? "" : hash;

        List<DoorPart> sanitized = new ArrayList<>();
        if (parts != null) {
            for (DoorPart part : parts) {
                if (part == null || sanitized.size() >= MAX_PARTS) break;
                int index = sanitized.size();
                int parent = part.parent() >= index ? -1 : part.parent();
                sanitized.add(new DoorPart(part.name(), part.modelGroup(), parent, part.pivot(),
                    part.keys(), part.attachedModelName(), part.attachedModel(), part.attachedHash()));
            }
        }
        if (sanitized.isEmpty()) sanitized.add(DoorPart.defaultPart());
        this.parts = List.copyOf(sanitized);
    }

    public String modelName() { return modelName; }
    public byte[] modelData() { return Arrays.copyOf(modelData, modelData.length); }
    public int durationTicks() { return durationTicks; }
    public ActivationMode activationMode() { return activationMode; }
    public boolean invertedRedstone() { return invertedRedstone; }
    public BezierCurve curve() { return curve; }
    public List<DoorPart> parts() { return parts; }
    public DoorSound openSound() { return openSound; }
    public DoorSound closeSound() { return closeSound; }
    public String modelHash() { return modelHash; }
    public boolean hasImportedModel() { return modelData.length > 0 || !modelHash.isEmpty(); }

    public CompoundTag save() {
        CompoundTag tag = new CompoundTag();
        tag.putInt("Version", 4);
        tag.putString("ModelName", modelName);
        tag.putByteArray("ModelData", modelData);
        if (!modelHash.isEmpty()) tag.putString("ModelHash", modelHash);
        saveModelPose(tag);
        tag.putInt("Duration", durationTicks);
        tag.putString("Activation", activationMode.name());
        tag.putBoolean("InvertRedstone", invertedRedstone);
        tag.put("Curve", curve.save());
        ListTag list = new ListTag();
        for (DoorPart part : parts) list.add(part.save());
        tag.put("Parts", list);
        tag.put("OpenSound", openSound.save());
        tag.put("CloseSound", closeSound.save());
        return tag;
    }

    private void saveModelPose(CompoundTag tag) {
        if (!animationClip.isEmpty()) tag.putString("BbAnimation", animationClip);
        if (!DoorVec3.ZERO.equals(modelOffset)) tag.put("ModelOffset", modelOffset.save());
        if (!DoorVec3.ZERO.equals(modelRotation)) tag.put("ModelRotation", modelRotation.save());
    }

    public CompoundTag saveCompact() {
        CompoundTag tag = new CompoundTag();
        tag.putInt("Version", 4);
        tag.putString("ModelName", modelName);
        if (!modelHash.isEmpty()) tag.putString("ModelHash", modelHash);
        saveModelPose(tag);
        tag.putInt("Duration", durationTicks);
        tag.putString("Activation", activationMode.name());
        tag.putBoolean("InvertRedstone", invertedRedstone);
        tag.put("Curve", curve.save());
        ListTag list = new ListTag();
        for (DoorPart part : parts) list.add(part.saveCompact());
        tag.put("Parts", list);
        tag.put("OpenSound", openSound.saveCompact());
        tag.put("CloseSound", closeSound.saveCompact());
        return tag;
    }

    public static DoorDefinition load(CompoundTag tag) {
        if (tag == null || tag.isEmpty()) return DEFAULT;
        byte[] model = tag.getByteArray("ModelData");
        if (model.length > 0 && !ModelPayload.isValid(model)) model = new byte[0];
        List<DoorPart> parts = new ArrayList<>();
        ListTag list = tag.getList("Parts", Tag.TAG_COMPOUND);
        BezierCurve curve = BezierCurve.load(tag.getCompound("Curve"));
        for (int i = 0; i < list.size() && i < MAX_PARTS; i++) {
            CompoundTag partTag = list.getCompound(i);
            DoorPart part = DoorPart.load(partTag);
            if (!partTag.contains("Keys")) part = part.withFirstCurve(curve);
            parts.add(part);
        }
        return new DoorDefinition(tag.getString("ModelName"), model, tag.getInt("Duration"),
            ActivationMode.parse(tag.getString("Activation")), tag.getBoolean("InvertRedstone"),
            curve, parts,
            DoorSound.load(tag.getCompound("OpenSound")), DoorSound.load(tag.getCompound("CloseSound")),
            tag.getString("ModelHash"), tag.getString("BbAnimation"), DoorVec3.load(tag.getCompound("ModelOffset")),
            DoorVec3.load(tag.getCompound("ModelRotation")));
    }

    public boolean validForNetwork() {
        if (modelData.length > ModelPayload.MAX_COMPRESSED_BYTES || !ModelPayload.isValid(modelData)
            || openSound.data().length > SoundPayload.MAX_COMPRESSED_BYTES || !SoundPayload.isValid(openSound.data())
            || closeSound.data().length > SoundPayload.MAX_COMPRESSED_BYTES || !SoundPayload.isValid(closeSound.data())
            || parts.size() < 1 || parts.size() > MAX_PARTS) {
            return false;
        }
        for (DoorPart part : parts) {
            if (part.attachedModel().length > ModelPayload.MAX_COMPRESSED_BYTES
                || (part.attachedModel().length > 0 && !ModelPayload.isValid(part.attachedModel()))) {
                return false;
            }
            for (DoorKeyframe key : part.keys()) {
                if (key.sound().data().length > SoundPayload.MAX_COMPRESSED_BYTES
                    || !SoundPayload.isValid(key.sound().data())) {
                    return false;
                }
            }
        }
        return true;
    }

    private static String clean(String value, String fallback, int maxLength) {
        String result = value == null ? "" : value.replaceAll("\\p{Cntrl}", "").trim();
        if (result.isEmpty()) result = fallback;
        return result.length() > maxLength ? result.substring(0, maxLength) : result;
    }
}
