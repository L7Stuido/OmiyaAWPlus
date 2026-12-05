package jp.omiyalab.omiyaaw.model;

import jp.omiyalab.omiyaaw.animation.ModelPayload;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Client-side cache for compressed Blockbench payloads.
 *
 * <p>A block entity may be rendered thousands of times per second, so parsing
 * and registering textures during each frame is both wasteful and unsafe. The
 * cache key is a digest of the compressed bytes, which also means two doors
 * sharing a definition reuse the same parsed model and texture handles.</p>
 */
public final class BbModelLoader {
    private static final Map<String, BbModelDefinition> CACHE = new ConcurrentHashMap<>();

    private BbModelLoader() {}

    /** Return a cached model, or {@code null} for an empty/malformed payload. */
    public static BbModelDefinition get(byte[] compressed) {
        if (compressed == null || compressed.length == 0) return null;
        final String key = key(compressed);
        BbModelDefinition existing = CACHE.get(key);
        if (existing != null) return existing;
        try {
            String json = ModelPayload.decompress(compressed);
            BbModelDefinition parsed = BbModelDefinition.parse(json);
            BbModelDefinition raced = CACHE.putIfAbsent(key, parsed);
            if (raced != null) {
                parsed.close();
                return raced;
            }
            return parsed;
        } catch (IOException | RuntimeException exception) {
            jp.omiyalab.omiyaaw.OmiyaAW.LOGGER.warn("Failed to parse imported bbmodel: {}", exception.toString());
            return null;
        }
    }

    /** Parse a payload without retaining it in the cache (useful for previews). */
    public static BbModelDefinition parse(byte[] compressed) throws IOException {
        if (compressed == null || compressed.length == 0) return null;
        return BbModelDefinition.parse(ModelPayload.decompress(compressed));
    }

    /** Release all cached dynamic textures. Call on a client resource reload/shutdown. */
    public static void clear() {
        for (BbModelDefinition model : CACHE.values()) {
            try {
                model.close();
            } catch (RuntimeException ignored) {
                // A client can be shutting down while resources are being released.
            }
        }
        CACHE.clear();
    }

    private static String key(byte[] bytes) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(bytes));
        } catch (NoSuchAlgorithmException impossible) {
            // Every Java runtime required by Minecraft provides SHA-256. Keep a
            // deterministic fallback for unusual test runtimes nevertheless.
            return Integer.toHexString(java.util.Arrays.hashCode(bytes));
        }
    }
}
