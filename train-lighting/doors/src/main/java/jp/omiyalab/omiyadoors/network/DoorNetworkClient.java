package jp.omiyalab.omiyadoors.network;

import java.util.List;
import jp.omiyalab.omiyadoors.animation.ContentHash;
import jp.omiyalab.omiyadoors.animation.DoorAssets;
import jp.omiyalab.omiyadoors.animation.DoorDefinition;
import jp.omiyalab.omiyadoors.block.ConfigurableDoorBlockEntity;
import jp.omiyalab.omiyadoors.client.cache.DoorAssetCache;
import jp.omiyalab.omiyadoors.client.sound.DoorMotionSounds;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;

@OnlyIn(Dist.CLIENT)
public final class DoorNetworkClient {
    private DoorNetworkClient() {}

    public static void playSound(PlayDoorSoundPayload payload) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null) return;
        if (!(minecraft.level.getBlockEntity(payload.pos()) instanceof ConfigurableDoorBlockEntity door)) return;
        double from = door.linearProgress(0);
        if (from == (payload.opening() ? 1 : 0) && door.targetOpen() == payload.opening()) return;
        door.playLocal(payload.opening());
        DoorMotionSounds.start(minecraft.level, door, payload.opening(), from, minecraft.level.getGameTime(),
            payload.pos()::getCenter);
    }

    public static void playSound(TimedDoorSoundPayload payload) {
        var level = Minecraft.getInstance().level;
        if (level == null || !(level.getBlockEntity(payload.pos()) instanceof ConfigurableDoorBlockEntity door)) return;
        long now = level.getGameTime();
        if (!Float.isFinite(payload.from())) return;
        long age = Math.max(0, now - payload.start());
        door.forceMountedAnimation(payload.opening(), payload.from(), Math.min(now, payload.start()));
        if (payload.finishedAt(now, door.definition().durationTicks())) {
            DoorMotionSounds.end(door);
            return;
        }
        double from = age <= 1 ? payload.from() : door.linearProgress(0);
        DoorMotionSounds.start(level, door, payload.opening(), from, payload.start(),
            payload.pos()::getCenter);
    }

    public static void hydrate(ConfigurableDoorBlockEntity door) {
        if (door == null) return;
        DoorDefinition hydrated = DoorAssets.hydrate(door.definition(), DoorAssetCache::get);
        door.replaceDefinition(hydrated);
        List<String> missing = DoorAssets.missing(hydrated, DoorAssetCache::get);
        if (!missing.isEmpty()) DoorAssetSync.request(door.getBlockPos(), missing);
    }

    public static void cache(DoorDefinition definition) {
        DoorAssetCache.put(definition);
    }

    public static void acceptAsset(DoorAssetChunkPayload payload) {
        byte[] joined = DoorAssetSync.assemble(payload);
        if (joined == null || !ContentHash.valid(payload.hash())) return;
        if (!payload.hash().equals(ContentHash.of(joined))) return;
        DoorAssetCache.put(payload.hash(), joined);
        Minecraft minecraft = Minecraft.getInstance();
        Level level = minecraft.level;
        BlockPos pos = payload.pos();
        if (level != null && level.getBlockEntity(pos) instanceof ConfigurableDoorBlockEntity door) {
            hydrate(door);
        }
    }
}
