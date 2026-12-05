package jp.omiyalab.omiyaaw.animation;

import net.minecraft.nbt.CompoundTag;

/** One independently animated Blockbench group; parent indexes form multi-hinge chains. */
public record DoorPart(
    String name,
    String modelGroup,
    int parent,
    DoorVec3 pivot,
    DoorVec3 closedPosition,
    DoorVec3 openPosition,
    DoorVec3 closedRotation,
    DoorVec3 openRotation,
    String attachedModelName,
    byte[] attachedModel
) {
    public DoorPart {
        name = clean(name, "Part");
        modelGroup = clean(modelGroup, "root");
        parent = Math.max(-1, Math.min(32 - 1, parent));
        pivot = pivot == null ? DoorVec3.ZERO : pivot;
        closedPosition = closedPosition == null ? DoorVec3.ZERO : closedPosition;
        openPosition = openPosition == null ? DoorVec3.ZERO : openPosition;
        closedRotation = closedRotation == null ? DoorVec3.ZERO : closedRotation;
        openRotation = openRotation == null ? DoorVec3.ZERO : openRotation;
        attachedModelName = clean(attachedModelName, "");
        attachedModel = attachedModel == null || attachedModel.length > ModelPayload.MAX_COMPRESSED_BYTES
            ? new byte[0] : java.util.Arrays.copyOf(attachedModel, attachedModel.length);
        if (attachedModel.length > 0 && !ModelPayload.isValid(attachedModel)) attachedModel = new byte[0];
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
        return attachedModel.length > 0;
    }

    public byte[] attachedModel() {
        return java.util.Arrays.copyOf(attachedModel, attachedModel.length);
    }

    public CompoundTag save() {
        CompoundTag tag = new CompoundTag();
        tag.putString("Name", name);
        tag.putString("Group", modelGroup);
        tag.putInt("Parent", parent);
        tag.put("Pivot", pivot.save());
        tag.put("ClosedPosition", closedPosition.save());
        tag.put("OpenPosition", openPosition.save());
        tag.put("ClosedRotation", closedRotation.save());
        tag.put("OpenRotation", openRotation.save());
        if (hasAttachedModel()) {
            tag.putString("AttachedName", attachedModelName);
            tag.putByteArray("AttachedModel", attachedModel);
        }
        return tag;
    }

    public static DoorPart load(CompoundTag tag) {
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
            && closedPosition.equals(that.closedPosition)
            && openPosition.equals(that.openPosition)
            && closedRotation.equals(that.closedRotation)
            && openRotation.equals(that.openRotation)
            && attachedModelName.equals(that.attachedModelName)
            && java.util.Arrays.equals(attachedModel, that.attachedModel);
    }

    @Override
    public int hashCode() {
        int result = java.util.Objects.hash(name, modelGroup, parent, pivot, closedPosition, openPosition,
            closedRotation, openRotation, attachedModelName);
        result = 31 * result + java.util.Arrays.hashCode(attachedModel);
        return result;
    }

    private static String clean(String value, String fallback) {
        String result = value == null ? "" : value.replaceAll("\\p{Cntrl}", "").trim();
        if (result.isEmpty()) result = fallback;
        return result.length() > 64 ? result.substring(0, 64) : result;
    }
}
