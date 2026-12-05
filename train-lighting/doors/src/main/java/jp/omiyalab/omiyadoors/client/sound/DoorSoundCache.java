package jp.omiyalab.omiyadoors.client.sound;

import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import jp.omiyalab.omiyadoors.animation.DoorSound;
import jp.omiyalab.omiyadoors.animation.SoundPayload;
import net.minecraft.resources.ResourceLocation;

public final class DoorSoundCache {
    private static final Map<String, byte[]> OGG_BY_HASH = new ConcurrentHashMap<>();

    private DoorSoundCache() {}

    public static ResourceLocation location(DoorSound sound) {
        String hash = store(sound);
        return hash == null ? null : ResourceLocation.fromNamespaceAndPath("omiyadoors", "dynamic/" + hash);
    }

    public static String store(DoorSound sound) {
        if (sound == null || !sound.isCustom()) return null;
        try {
            byte[] ogg = SoundPayload.decompress(sound.data());
            String hash = key(sound.data());
            OGG_BY_HASH.put(hash, ogg);
            return hash;
        } catch (IOException | RuntimeException ignored) {
            return null;
        }
    }

    public static byte[] ogg(ResourceLocation location) {
        if (location == null || !"omiyadoors".equals(location.getNamespace())) return null;
        String path = location.getPath();
        if (!path.startsWith("dynamic/")) return null;
        return OGG_BY_HASH.get(path.substring("dynamic/".length()));
    }

    public static void clear() {
        OGG_BY_HASH.clear();
    }

    private static String key(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException impossible) {
            return Integer.toHexString(java.util.Arrays.hashCode(bytes));
        }
    }
}
