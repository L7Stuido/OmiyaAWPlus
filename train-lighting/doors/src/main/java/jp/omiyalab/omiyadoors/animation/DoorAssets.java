package jp.omiyalab.omiyadoors.animation;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

public final class DoorAssets {
    private DoorAssets() {}

    public static Map<String, byte[]> blobs(DoorDefinition definition) {
        Map<String, byte[]> blobs = new LinkedHashMap<>();
        if (definition == null) return blobs;
        put(blobs, definition.modelData());
        put(blobs, definition.openSound().data());
        put(blobs, definition.closeSound().data());
        for (DoorPart part : definition.parts()) {
            put(blobs, part.attachedModel());
            for (DoorKeyframe key : part.keys()) put(blobs, key.sound().data());
        }
        return blobs;
    }

    public static List<String> missing(DoorDefinition definition, Function<String, byte[]> lookup) {
        List<String> hashes = new ArrayList<>();
        if (definition == null) return hashes;
        collectMissing(hashes, definition.modelHash(), definition.modelData(), lookup);
        collectMissing(hashes, definition.openSound().hash(), definition.openSound().data(), lookup);
        collectMissing(hashes, definition.closeSound().hash(), definition.closeSound().data(), lookup);
        for (DoorPart part : definition.parts()) {
            collectMissing(hashes, part.attachedHash(), part.attachedModel(), lookup);
            for (DoorKeyframe key : part.keys()) {
                collectMissing(hashes, key.sound().hash(), key.sound().data(), lookup);
            }
        }
        return hashes;
    }

    public static DoorDefinition hydrate(DoorDefinition definition, Function<String, byte[]> lookup) {
        if (definition == null) return DoorDefinition.DEFAULT;
        byte[] model = fill(definition.modelData(), definition.modelHash(), lookup);
        DoorSound open = fillSound(definition.openSound(), lookup);
        DoorSound close = fillSound(definition.closeSound(), lookup);
        List<DoorPart> parts = new ArrayList<>();
        for (DoorPart part : definition.parts()) {
            byte[] attached = fill(part.attachedModel(), part.attachedHash(), lookup);
            List<DoorKeyframe> keys = new ArrayList<>();
            for (DoorKeyframe key : part.keys()) {
                keys.add(key.withSound(fillSound(key.sound(), lookup)));
            }
            parts.add(new DoorPart(part.name(), part.modelGroup(), part.parent(), part.pivot(),
                keys, part.attachedModelName(), attached, part.attachedHash()));
        }
        return new DoorDefinition(definition.modelName(), model, definition.durationTicks(),
            definition.activationMode(), definition.invertedRedstone(), definition.curve(), parts,
            open, close, definition.modelHash(), definition.animationClip(), definition.modelOffset(), definition.modelRotation());
    }

    private static void put(Map<String, byte[]> blobs, byte[] data) {
        if (data == null || data.length == 0) return;
        blobs.putIfAbsent(ContentHash.of(data), data);
    }

    private static void collectMissing(List<String> hashes, String hash, byte[] data,
                                       Function<String, byte[]> lookup) {
        if (data != null && data.length > 0) return;
        if (!ContentHash.valid(hash)) return;
        if (lookup.apply(hash) != null) return;
        if (!hashes.contains(hash)) hashes.add(hash);
    }

    private static byte[] fill(byte[] data, String hash, Function<String, byte[]> lookup) {
        if (data != null && data.length > 0) return data;
        if (!ContentHash.valid(hash)) return data == null ? new byte[0] : data;
        byte[] found = lookup.apply(hash);
        return found == null ? new byte[0] : found;
    }

    private static DoorSound fillSound(DoorSound sound, Function<String, byte[]> lookup) {
        if (sound == null || !sound.pending()) return sound;
        byte[] found = lookup.apply(sound.hash());
        return found == null ? sound : sound.withData(found);
    }
}
