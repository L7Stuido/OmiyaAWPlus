package jp.omiyalab.omiyadoors.client.cache;

import jp.omiyalab.omiyadoors.animation.DoorDefinition;
import jp.omiyalab.omiyadoors.asset.DoorAssetStore;

public final class DoorAssetCache {
    private DoorAssetCache() {}

    public static void put(DoorDefinition definition) {
        DoorAssetStore.put(definition);
    }

    public static void put(String hash, byte[] data) {
        DoorAssetStore.put(hash, data);
    }

    public static byte[] get(String hash) {
        return DoorAssetStore.get(hash);
    }
}
