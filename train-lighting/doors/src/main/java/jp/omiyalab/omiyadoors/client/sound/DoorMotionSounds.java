package jp.omiyalab.omiyadoors.client.sound;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Supplier;
import jp.omiyalab.omiyadoors.OmiyaDoors;
import jp.omiyalab.omiyadoors.animation.DoorDefinition;
import jp.omiyalab.omiyadoors.animation.DoorKeyframe;
import jp.omiyalab.omiyadoors.animation.DoorSound;
import jp.omiyalab.omiyadoors.animation.DoorTimeline;
import jp.omiyalab.omiyadoors.block.ConfigurableDoorBlockEntity;
import jp.omiyalab.omiyadoors.block.DoorRange;
import jp.omiyalab.omiyadoors.client.DoorPreviewState;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;

@EventBusSubscriber(modid = OmiyaDoors.MOD_ID, value = Dist.CLIENT)
public final class DoorMotionSounds {
    private static Level world;
    private static DoorSoundBatch<Runnable> batch = new DoorSoundBatch<>();
    private static final Map<ConfigurableDoorBlockEntity, Motion> active = new HashMap<>();

    private DoorMotionSounds() {}

    // Only a live transition creates a cursor. Rendering, chunk snapshots and model hydration never do.
    static final class Cursor {
        private double previous;
        private long lastTick;
        private final boolean opening;

        Cursor(double from, long tick, boolean opening) {
            previous = from;
            lastTick = tick;
            this.opening = opening;
        }

        boolean advance(long tick, double progress, DoorDefinition definition,
                        Consumer<DoorKeyframe> emit) {
            if (tick == lastTick) return true;
            boolean continuous = tick == lastTick + 1 && (opening ? progress >= previous : progress <= previous);
            if (continuous) {
                for (var part : definition.parts()) {
                    for (var key : part.keys()) {
                        if (key.hasSound() && DoorTimeline.departed(previous, progress, key.at())) emit.accept(key);
                    }
                }
            }
            previous = progress;
            lastTick = tick;
            return progress != (opening ? 1 : 0);
        }
    }

    private record Motion(long start, boolean opening, Cursor cursor, Supplier<Vec3> position) {}

    public static void start(Level level, ConfigurableDoorBlockEntity door, boolean opening, double from,
                             long actionTick, Supplier<Vec3> position) {
        if (level == null || level != Minecraft.getInstance().level) return;
        useWorld(level);
        long now = level.getGameTime();
        Motion motion = new Motion(actionTick, opening, new Cursor(from, now, opening), position);
        end(door);
        var definition = door.definition();
        if (from != (opening ? 1 : 0) && definition.parts().stream()
                .anyMatch(part -> part.keys().stream().anyMatch(DoorKeyframe::hasSound))) {
            active.put(door, motion);
        }
        offer(door, motion, -1, opening ? definition.openSound() : definition.closeSound());
    }

    public static void end(ConfigurableDoorBlockEntity door) {
        active.remove(door);
        DoorSoundPlayer.stop(door);
    }

    private static void offer(ConfigurableDoorBlockEntity door, Motion motion, float frame, DoorSound sound) {
        if (sound.isSilent() || sound.pending()) return;
        var mc = Minecraft.getInstance();
        Vec3 source = motion.position.get();
        if (source == null || mc.player == null) return;
        // Use projected distance for Sable, but pass its storage position to Sable's moving-sound hook.
        Vec3 center = DoorRange.worldCenter(world, source);
        double distance = mc.gameRenderer.getMainCamera().getPosition().distanceToSqr(center);
        var pos = BlockPos.containing(source);
        var definition = door.definition();
        float groupFrame = frame;
        if (frame == (motion.opening ? 0 : 1) && (motion.opening || sound.isCustom())) {
            // The same clip can be assigned to both the action and its first departing frame.
            groupFrame = -1;
        }
        batch.offer(definition, motion.start, motion.opening, groupFrame, sound, distance, world.getGameTime(), () -> {
            if (door.isRemoved() || door.targetOpen() != motion.opening) return;
            if (frame < 0) DoorSoundPlayer.playAction(world, pos, sound, motion.opening, door);
            else DoorSoundPlayer.playCue(world, pos, sound);
        });
    }

    @SubscribeEvent
    public static void tick(ClientTickEvent.Post event) {
        var mc = Minecraft.getInstance();
        useWorld(mc.level);
        if (world == null) return;
        if (mc.isPaused()) {
            // Local animations may use the real-time clock while the client tick clock is paused.
            active.values().forEach(motion -> motion.cursor.lastTick = Long.MIN_VALUE);
            return;
        }
        long tick = world.getGameTime();
        active.entrySet().removeIf(entry -> {
            var door = entry.getKey();
            var motion = entry.getValue();
            if (door.isRemoved() || door.targetOpen() != motion.opening || motion.position.get() == null) return true;
            return !motion.cursor.advance(tick, door.linearProgress(0), door.definition(), key -> {
                if (!DoorPreviewState.isEditing(door)) offer(door, motion, key.at(), key.sound());
            });
        });
        batch.flush(tick, Runnable::run);
    }

    private static void useWorld(Level level) {
        if (world == level) return;
        world = level;
        active.clear();
        batch = new DoorSoundBatch<>();
        DoorSoundPlayer.clear();
    }
}
