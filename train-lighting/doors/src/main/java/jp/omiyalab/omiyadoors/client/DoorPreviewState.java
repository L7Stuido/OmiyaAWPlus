package jp.omiyalab.omiyadoors.client;

import jp.omiyalab.omiyadoors.animation.DoorDefinition;
import jp.omiyalab.omiyadoors.block.ConfigurableDoorBlockEntity;
import jp.omiyalab.omiyadoors.block.CollisionSide;
import net.minecraft.core.BlockPos;

/** Ephemeral editor state. It is never written to the world or sent each frame. */
public final class DoorPreviewState {
    private static BlockPos editedPos;
    private static DoorDefinition definition;
    private static CollisionSide collisionSide = CollisionSide.LEGACY;
    private static double progress;
    private static int selectedPart;
    private static int selectedKey;
    private static int hoveredAxis = -1;
    private static DoorGizmoMode gizmoMode = DoorGizmoMode.TRANSLATE;

    public enum DoorGizmoMode { TRANSLATE, ROTATE, PIVOT }

    private DoorPreviewState() {}

    public static void begin(BlockPos pos, DoorDefinition value) {
        editedPos = pos == null ? null : pos.immutable();
        definition = value;
        progress = 0.0D;
        selectedPart = 0;
        selectedKey = 0;
    }

    public static void update(DoorDefinition value, double valueProgress) {
        definition = value;
        progress = Math.max(0.0D, Math.min(1.0D, valueProgress));
    }

    public static void selectPart(int index) {
        selectedPart = Math.max(0, index);
        selectedKey = 0;
    }

    public static void selectKey(int index) {
        selectedKey = Math.max(0, index);
    }

    public static void hoverAxis(int axis) {
        hoveredAxis = axis;
    }

    public static void collisionSide(CollisionSide side) {
        collisionSide = side;
    }

    public static CollisionSide collisionSide() {
        return collisionSide;
    }

    public static void gizmoMode(DoorGizmoMode mode) {
        gizmoMode = mode == null ? DoorGizmoMode.TRANSLATE : mode;
    }

    public static void end(BlockPos pos) {
        if (editedPos != null && editedPos.equals(pos)) {
            editedPos = null;
            definition = null;
            collisionSide = CollisionSide.LEGACY;
            progress = 0.0D;
            selectedPart = 0;
            selectedKey = 0;
            hoveredAxis = -1;
            gizmoMode = DoorGizmoMode.TRANSLATE;
        }
    }

    public static DoorDefinition definitionFor(ConfigurableDoorBlockEntity door) {
        return isEditing(door) && definition != null ? definition : door.definition();
    }

    public static double progressFor(ConfigurableDoorBlockEntity door, float partialTick) {
        return isEditing(door) ? progress : door.easedProgress(partialTick);
    }

    public static int selectedKey() {
        return selectedKey;
    }

    public static int selectedPart() {
        return selectedPart;
    }

    public static int hoveredAxis() {
        return hoveredAxis;
    }

    public static DoorGizmoMode gizmoMode() {
        return gizmoMode;
    }

    public static boolean isEditing(ConfigurableDoorBlockEntity door) {
        return editedPos != null && editedPos.equals(door.getBlockPos());
    }

}
