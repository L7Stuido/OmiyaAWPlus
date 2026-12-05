package jp.omiyalab.omiyadoors.network;

import jp.omiyalab.omiyadoors.animation.DoorDefinition;
import jp.omiyalab.omiyadoors.asset.DoorAssetStore;

public final class DoorAssetIndex {
    private DoorAssetIndex() {}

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
