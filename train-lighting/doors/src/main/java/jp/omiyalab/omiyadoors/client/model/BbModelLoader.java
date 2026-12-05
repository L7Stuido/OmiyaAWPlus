package jp.omiyalab.omiyadoors.client.model;

import jp.omiyalab.omiyadoors.animation.ModelPayload;

import java.io.IOException;
import java.util.Map;

/**
 * Client-side cache for compressed Blockbench payloads.
 *
 * <p>A block entity may be rendered thousands of times per second, so parsing and registering
 * textures during each frame is both wasteful and unsafe. The cache key is a digest of the
 * compressed bytes, which also means two doors sharing a definition reuse the same parsed model and
 * texture handles.
 */
public final class BbModelLoader {
    private static final Map<String, BbModelDefinition> CACHE = new java.util.HashMap<>();
    private static final Map<String, Long> used = new java.util.HashMap<>();
    private static final Map<String, String> failures = new java.util.HashMap<>();
    private static long ticks;

    private BbModelLoader() {}

    public static BbModelDefinition get(byte[] compressed) {
        return get(jp.omiyalab.omiyadoors.animation.ContentHash.of(compressed), () -> compressed);
    }

    public static BbModelDefinition get(String hash, java.util.function.Supplier<byte[]> bytes) {
        if (hash.isEmpty()) return null;
        used.put(hash, ticks);
        if (failures.containsKey(hash)) return null;
        var existing = CACHE.get(hash);
        if (existing != null) return existing;
        var payload = bytes.get();
        if (payload == null || payload.length == 0) return null;
        try {
            return load(hash, payload);
        } catch (IOException e) {
            jp.omiyalab.omiyadoors.OmiyaDoors.LOGGER.warn(
                    "Imported bbmodel {}: {}", hash, e.getMessage());
            return null;
        }
    }

    public static BbModelDefinition load(byte[] compressed) throws IOException {
        return load(jp.omiyalab.omiyadoors.animation.ContentHash.of(compressed), compressed);
    }

    private static BbModelDefinition load(String hash, byte[] bytes) throws IOException {
        used.put(hash, ticks);
        if (failures.containsKey(hash)) throw new IOException(failures.get(hash));
        var model = CACHE.get(hash);
        if (model != null) return model;
        try {
            model = parse(bytes);
            if (model != null) CACHE.put(hash, model);
            return model;
        } catch (IOException | RuntimeException e) {
            String reason = e.getMessage() == null ? e.toString() : e.getMessage();
            failures.put(hash, reason);
            throw new IOException(reason, e);
        }
    }

    public static BbModelDefinition parse(byte[] compressed) throws IOException {
        if (compressed == null || compressed.length == 0) return null;
        return BbModelDefinition.parse(ModelPayload.decompress(compressed));
    }

    public static void sweep(
            java.util.function.Consumer<
                            java.util.function.Consumer<
                                    jp.omiyalab.omiyadoors.animation.DoorDefinition>>
                    owners) {
        if (++ticks % 20 != 0) return;
        owners.accept(
                def -> {
                    if (used.containsKey(def.modelHash())) used.put(def.modelHash(), ticks);
                    for (var p : def.parts())
                        if (used.containsKey(p.attachedHash())) used.put(p.attachedHash(), ticks);
                });
        used.entrySet()
                .removeIf(
                        e -> {
                            if (ticks - e.getValue() < 40) return false;
                            var old = CACHE.remove(e.getKey());
                            if (old != null) old.close();
                            failures.remove(e.getKey());
                            return true;
                        });
    }

    public static void clear() {
        CACHE.values().forEach(BbModelDefinition::close);
        CACHE.clear();
        failures.clear();
        used.clear();
    }
}
