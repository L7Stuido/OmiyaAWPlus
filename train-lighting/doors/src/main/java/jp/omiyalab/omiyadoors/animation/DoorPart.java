package jp.omiyalab.omiyadoors.animation;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

/** One independently animated Blockbench group; parent indexes form multi-hinge chains. */
public record DoorPart(
    String name,
    String modelGroup,
    int parent,
    DoorVec3 pivot,
    List<DoorKeyframe> keys,
    String attachedModelName,
    byte[] attachedModel,
    String attachedHash
) {
    public DoorPart {
        name = clean(name, "Part");
        modelGroup = clean(modelGroup, "root");
        parent = Math.max(-1, Math.min(DoorDefinition.MAX_PARTS - 1, parent));
        pivot = pivot == null ? DoorVec3.ZERO : pivot;
        keys = sanitizeKeys(keys);
        attachedModelName = clean(attachedModelName, "");
        attachedModel = attachedModel == null || attachedModel.length > ModelPayload.MAX_COMPRESSED_BYTES
            ? new byte[0] : java.util.Arrays.copyOf(attachedModel, attachedModel.length);
        if (attachedModel.length > 0 && !ModelPayload.isValid(attachedModel)) attachedModel = new byte[0];
        if (attachedModel.length > 0) attachedHash = ContentHash.of(attachedModel);
        else attachedHash = attachedHash == null ? "" : attachedHash.replaceAll("[^0-9a-f]", "");
        if (attachedHash.length() != 64) attachedHash = "";
    }

    public DoorPart(String name, String modelGroup, int parent, DoorVec3 pivot, List<DoorKeyframe> keys,
                    String attachedModelName, byte[] attachedModel) {
        this(name, modelGroup, parent, pivot, keys, attachedModelName, attachedModel, ContentHash.of(attachedModel));
    }

    public DoorPart(String name, String modelGroup, int parent, DoorVec3 pivot, DoorVec3 closedPosition,
                    DoorVec3 openPosition, DoorVec3 closedRotation, DoorVec3 openRotation,
                    String attachedModelName, byte[] attachedModel) {
        this(name, modelGroup, parent, pivot, List.of(
            DoorKeyframe.start(closedPosition, closedRotation, BezierCurve.DEFAULT),
            DoorKeyframe.end(openPosition, openRotation)
        ), attachedModelName, attachedModel);
    }

    public DoorPart(String name, String modelGroup, int parent, DoorVec3 pivot, DoorVec3 closedPosition,
                    DoorVec3 openPosition, DoorVec3 closedRotation, DoorVec3 openRotation) {
        this(name, modelGroup, parent, pivot, closedPosition, openPosition, closedRotation, openRotation, "", new byte[0]);
    }

    public static DoorPart defaultPart() {
        return new DoorPart("Door", "root", -1, new DoorVec3(0, 0, 0),
            DoorVec3.ZERO, DoorVec3.ZERO, DoorVec3.ZERO, new DoorVec3(0, 90, 0));
    }

    public boolean hasAttachedModel() {
        return attachedModel.length > 0 || (attachedHash != null && !attachedHash.isEmpty());
    }

    public byte[] attachedModel() {
        return java.util.Arrays.copyOf(attachedModel, attachedModel.length);
    }

    public List<DoorKeyframe> keys() {
        return keys;
    }

    public DoorVec3 closedPosition() {
        return keys.getFirst().position();
    }

    public DoorVec3 openPosition() {
        return keys.getLast().position();
    }

    public DoorVec3 closedRotation() {
        return keys.getFirst().rotation();
    }

    public DoorVec3 openRotation() {
        return keys.getLast().rotation();
    }

    public DoorKeyframe key(int index) {
        int i = Math.max(0, Math.min(keys.size() - 1, index));
        return keys.get(i);
    }

    public DoorPart withKey(int index, DoorKeyframe key) {
        if (key == null) return this;
        List<DoorKeyframe> next = new ArrayList<>(keys);
        int i = Math.max(0, Math.min(next.size() - 1, index));
        next.set(i, i == 0 ? key.withAt(0.0F) : i == next.size() - 1 ? key.withAt(1.0F) : key);
        return new DoorPart(name, modelGroup, parent, pivot, next, attachedModelName, attachedModel, attachedHash);
    }

    public DoorPart withKeys(List<DoorKeyframe> value) {
        return new DoorPart(name, modelGroup, parent, pivot, value, attachedModelName, attachedModel, attachedHash);
    }

    public DoorPart withFirstCurve(BezierCurve curve) {
        return withKey(0, keys.getFirst().withCurve(curve));
    }

    public DoorPart withName(String value) {
        return new DoorPart(value, modelGroup, parent, pivot, keys, attachedModelName, attachedModel, attachedHash);
    }

    public DoorPart withGroup(String value) {
        return new DoorPart(name, value, parent, pivot, keys, attachedModelName, attachedModel, attachedHash);
    }

    public DoorPart withParent(int value) {
        return new DoorPart(name, modelGroup, value, pivot, keys, attachedModelName, attachedModel, attachedHash);
    }

    public DoorPart withPivot(DoorVec3 value) {
        DoorVec3 next = value == null ? DoorVec3.ZERO : value;
        if (next.equals(pivot)) return this;
        DoorVec3 delta = new DoorVec3(pivot.x() - next.x(), pivot.y() - next.y(), pivot.z() - next.z());
        List<DoorKeyframe> compensated = new ArrayList<>(keys.size());
        for (DoorKeyframe key : keys) {
            DoorVec3 rotated = DoorTransforms.rotate(delta, key.rotation());
            compensated.add(key.withPosition(new DoorVec3(
                key.position().x() + delta.x() - rotated.x(),
                key.position().y() + delta.y() - rotated.y(),
                key.position().z() + delta.z() - rotated.z())));
        }
        return new DoorPart(name, modelGroup, parent, next, compensated, attachedModelName, attachedModel, attachedHash);
    }

    public DoorPart withAttached(String valueName, byte[] data) {
        return new DoorPart(name, modelGroup, parent, pivot, keys, valueName, data);
    }

    public DoorPart insertKeyAfter(int index) {
        if (keys.size() >= DoorKeyframe.MAX_PER_PART) return this;
        int i = Math.max(0, Math.min(keys.size() - 2, index));
        DoorKeyframe from = keys.get(i);
        DoorKeyframe to = keys.get(i + 1);
        float at = (from.at() + to.at()) * 0.5F;
        List<DoorKeyframe> next = new ArrayList<>(keys);
        next.add(i + 1, new DoorKeyframe(at,
            DoorVec3.lerp(from.position(), to.position(), 0.5D),
            DoorVec3.lerp(from.rotation(), to.rotation(), 0.5D),
            BezierCurve.DEFAULT, DoorSound.SILENT));
        return withKeys(next);
    }

    public DoorPart removeKey(int index) {
        if (keys.size() <= 2 || index <= 0 || index >= keys.size() - 1) return this;
        List<DoorKeyframe> next = new ArrayList<>(keys);
        next.remove(index);
        return withKeys(next);
    }

    public CompoundTag save() {
        return save(false);
    }

    public CompoundTag saveCompact() {
        return save(true);
    }

    private CompoundTag save(boolean compact) {
        CompoundTag tag = new CompoundTag();
        tag.putString("Name", name);
        tag.putString("Group", modelGroup);
        tag.putInt("Parent", parent);
        tag.put("Pivot", pivot.save());
        tag.put("ClosedPosition", closedPosition().save());
        tag.put("OpenPosition", openPosition().save());
        tag.put("ClosedRotation", closedRotation().save());
        tag.put("OpenRotation", openRotation().save());
        ListTag list = new ListTag();
        for (DoorKeyframe key : keys) list.add(compact ? key.saveCompact() : key.save());
        tag.put("Keys", list);
        if (hasAttachedModel()) {
            tag.putString("AttachedName", attachedModelName);
            if (!compact && attachedModel.length > 0) tag.putByteArray("AttachedModel", attachedModel);
            else if (attachedHash != null && !attachedHash.isEmpty()) tag.putString("AttachedHash", attachedHash);
        }
        return tag;
    }

    public static DoorPart load(CompoundTag tag) {
        List<DoorKeyframe> loaded = new ArrayList<>();
        ListTag list = tag.getList("Keys", Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size() && i < DoorKeyframe.MAX_PER_PART; i++) {
            loaded.add(DoorKeyframe.load(list.getCompound(i)));
        }
        if (loaded.size() >= 2) {
            return new DoorPart(tag.getString("Name"), tag.getString("Group"), tag.getInt("Parent"),
                DoorVec3.load(tag.getCompound("Pivot")), loaded,
                tag.getString("AttachedName"), tag.getByteArray("AttachedModel"), tag.getString("AttachedHash"));
        }
        return new DoorPart(tag.getString("Name"), tag.getString("Group"), tag.getInt("Parent"),
            DoorVec3.load(tag.getCompound("Pivot")), DoorVec3.load(tag.getCompound("ClosedPosition")),
            DoorVec3.load(tag.getCompound("OpenPosition")), DoorVec3.load(tag.getCompound("ClosedRotation")),
            DoorVec3.load(tag.getCompound("OpenRotation")),
            tag.getString("AttachedName"), tag.getByteArray("AttachedModel"));
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) return true;
        if (!(other instanceof DoorPart that)) return false;
        return parent == that.parent
            && name.equals(that.name)
            && modelGroup.equals(that.modelGroup)
            && pivot.equals(that.pivot)
            && keys.equals(that.keys)
            && attachedModelName.equals(that.attachedModelName)
            && java.util.Arrays.equals(attachedModel, that.attachedModel);
    }

    @Override
    public int hashCode() {
        int result = java.util.Objects.hash(name, modelGroup, parent, pivot, keys, attachedModelName);
        result = 31 * result + java.util.Arrays.hashCode(attachedModel);
        return result;
    }

    private static List<DoorKeyframe> sanitizeKeys(List<DoorKeyframe> source) {
        List<DoorKeyframe> list = new ArrayList<>();
        if (source != null) {
            for (DoorKeyframe key : source) {
                if (key == null || list.size() >= DoorKeyframe.MAX_PER_PART) continue;
                list.add(key);
            }
        }
        if (list.size() < 2) {
            list.clear();
            list.add(DoorKeyframe.start(DoorVec3.ZERO, DoorVec3.ZERO, BezierCurve.DEFAULT));
            list.add(DoorKeyframe.end(DoorVec3.ZERO, new DoorVec3(0, 90, 0)));
        }
        list.sort(Comparator.comparingDouble(DoorKeyframe::at));
        list.set(0, list.getFirst().withAt(0.0F));
        list.set(list.size() - 1, list.getLast().withAt(1.0F));
        for (int i = 1; i < list.size() - 1; i++) {
            float min = list.get(i - 1).at() + 0.02F;
            float max = 1.0F - 0.02F * (list.size() - 1 - i);
            float at = Math.max(min, Math.min(max, list.get(i).at()));
            if (at != list.get(i).at()) list.set(i, list.get(i).withAt(at));
        }
        return List.copyOf(list);
    }

    private static String clean(String value, String fallback) {
        String result = value == null ? "" : value.replaceAll("\\p{Cntrl}", "").trim();
        if (result.isEmpty()) result = fallback;
        return result.length() > 64 ? result.substring(0, 64) : result;
    }
}
