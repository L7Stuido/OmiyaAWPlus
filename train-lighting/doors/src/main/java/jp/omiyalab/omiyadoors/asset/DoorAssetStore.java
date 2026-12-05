package jp.omiyalab.omiyadoors.asset;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import jp.omiyalab.omiyadoors.animation.ContentHash;
import jp.omiyalab.omiyadoors.animation.DoorAssets;
import jp.omiyalab.omiyadoors.animation.DoorDefinition;
import jp.omiyalab.omiyadoors.animation.ModelPayload;
import net.neoforged.fml.loading.FMLPaths;

/** Persistent SHA-256 blob store used by both dedicated servers and clients. */
public final class DoorAssetStore {
    private static final Map<String, byte[]> MEMORY = new ConcurrentHashMap<>();

    private DoorAssetStore() {}

    public static void put(DoorDefinition definition) {
        if (definition == null) return;
        DoorAssets.blobs(definition).forEach(DoorAssetStore::put);
    }

    public static void put(String hash, byte[] data) {
        if (!ContentHash.valid(hash) || data == null || data.length == 0) return;
        if (data.length > ModelPayload.MAX_COMPRESSED_BYTES) return;
        MEMORY.put(hash, data);
        Path file = file(hash);
        try {
            Files.createDirectories(file.getParent());
            if (!Files.exists(file)) Files.write(file, data);
        } catch (IOException ignored) {
        }
    }

    public static byte[] get(String hash) {
        if (!ContentHash.valid(hash)) return null;
        byte[] memory = MEMORY.get(hash);
        if (memory != null) return memory;
        Path file = file(hash);
        if (!Files.isRegularFile(file)) return null;
        try {
            byte[] data = Files.readAllBytes(file);
            if (data.length == 0 || data.length > ModelPayload.MAX_COMPRESSED_BYTES) return null;
            MEMORY.put(hash, data);
            return data;
        } catch (IOException ignored) {
            return null;
        }
    }

    public static DoorDefinition hydrate(DoorDefinition definition) {
        return DoorAssets.hydrate(definition, DoorAssetStore::get);
    }

    private static Path file(String hash) {
        return FMLPaths.GAMEDIR.get().resolve("omiyadoors").resolve("cache").resolve(hash + ".bin");
    }
}
