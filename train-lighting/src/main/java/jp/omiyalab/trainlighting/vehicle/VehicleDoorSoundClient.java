package jp.omiyalab.trainlighting.vehicle;

import jp.omiyalab.omiyadoors.animation.DoorDefinition;
import jp.omiyalab.omiyadoors.animation.DoorSound;
import jp.omiyalab.omiyadoors.animation.DoorTimeline;
import jp.omiyalab.omiyadoors.block.DoorRange;
import jp.omiyalab.omiyadoors.client.sound.DoorSoundBatch;
import jp.omiyalab.omiyadoors.client.sound.DoorSoundPlayer;
import moe.plushie.armourers_workshop.core.skin.door.IntegratedDoorAudio;
import moe.plushie.armourers_workshop.core.skin.door.IntegratedDoorSnapshot;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.Level;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import java.util.*;

@EventBusSubscriber(modid="omiya_train_lighting", value=Dist.CLIENT)
public final class VehicleDoorSoundClient {
    private record Source(BlockPos parent, String door) {}
    private record Key(float progress, DoorSound sound) {}
    private record Sounds(DoorDefinition definition, List<Key> keys, DoorSound start) {}
    private record Motion(VehicleDoorSounds event, PlacedDoors placed, Sounds sounds) {}
    private static final Map<Source, Motion> active = new HashMap<>();
    // Keep queued events invalidatable until the batch is played, even for doors with no keyed sounds.
    private static final Map<Source, Motion> queued = new HashMap<>();
    private static final Map<net.minecraft.world.level.block.entity.BlockEntity, Map<String, Source>> sources = new WeakHashMap<>();
    private static final Map<VehicleDoorModel, Map<String, Sounds>> presets = new WeakHashMap<>();
    private static DoorSoundBatch<Runnable> batch = new DoorSoundBatch<>();
    private static Level world;
    private static long lastTick;

    private VehicleDoorSoundClient() {}

    public static void receive(VehicleDoorSounds event) {
        var level = Minecraft.getInstance().level;
        if (level == null) return;
        useWorld(level);
        var owner = level.getBlockEntity(event.parent());
        if (owner == null) return;
        var source = sources.computeIfAbsent(owner, ignored -> new HashMap<>())
                .computeIfAbsent(event.door(), id -> new Source(event.parent(), id));
        active.remove(source);
        queued.remove(source);
        DoorSoundPlayer.stop(source);
        if (event.paused()) return;
        var placed = PlacedDoors.at(level, event.parent());
        if (placed == null) return;
        var spec = placed.model.doors.get(event.door());
        if (spec == null) return;
        long age = Math.max(0, level.getGameTime() - event.tick());
        double remaining = (event.opening() ? 1 - event.from() : event.from()) * spec.ticks();
        if (age >= remaining) return;
        var map = presets.computeIfAbsent(placed.model, ignored -> new HashMap<>());
        var sounds = map.computeIfAbsent(spec.door().id() + "/" + event.opening(), ignored -> read(placed, spec, event.opening()));
        var motion = new Motion(event, placed, sounds);
        if (!sounds.keys().isEmpty()) active.put(source, motion);
        if (event.playStart() && age <= 2) queue(level, source, motion, -1, sounds.start());
    }

    private static Sounds read(PlacedDoors placed, VehicleDoorModel.Spec spec, boolean opening) {
        var cfg = placed.config;
        var door = cfg.getCompound("doors").getCompound(spec.door().id());
        var open = IntegratedDoorAudio.resolve(cfg, door.getCompound("openSound"));
        var close = IntegratedDoorAudio.resolve(cfg, door.getCompound("closeSound"));
        var settings = new DoorDefinition(placed.skin.customName(), new byte[0], spec.ticks(),
                DoorDefinition.DEFAULT.activationMode(), false, DoorDefinition.DEFAULT.curve(), DoorDefinition.DEFAULT.parts(),
                open, close);
        String prefix = opening ? "open/" : "close/";
        var keyConfig = door.getCompound("keySounds");
        var keys = new ArrayList<Key>();
        String clip = opening || spec.door().closeClip().isEmpty() ? spec.door().openClip() : spec.door().closeClip();
        float length = placed.skin.animations().stream().filter(c -> c.name().equals(clip))
                .map(c -> c.duration()).findFirst().orElse(0f);
        for (String k : keyConfig.getAllKeys()) {
            if (!k.startsWith(prefix) || !(length > 0)) continue;
            CompoundTag frame = keyConfig.getCompound(k);
            float when = frame.getFloat("Time") / length;
            if (!Float.isFinite(when) || when < 0 || when > 1) continue;
            if (!opening && !spec.door().closeClip().isEmpty()) when = 1 - when;
            keys.add(new Key(when, IntegratedDoorAudio.resolve(cfg, frame)));
        }
        return new Sounds(settings, List.copyOf(keys), opening ? open : close);
    }

    @SubscribeEvent
    public static void tick(ClientTickEvent.Post event) {
        var level = Minecraft.getInstance().level;
        useWorld(level);
        if (level == null) return;
        if (!Minecraft.getInstance().isPaused() && level.tickRateManager().runsNormally()) VehicleDoorSync.advanceClientTick();
        long now = level.getGameTime();
        if (now != lastTick) {
            long previous = lastTick;
            lastTick = now;
            active.entrySet().removeIf(entry -> {
                var motion = entry.getValue();
                if (motion.placed().owner.isRemoved()) return true;
                var msg = motion.event();
                int duration = motion.sounds().definition().durationTicks();
                double step = (msg.opening() ? 1.0 : -1.0) / duration;
                double from = msg.from() + Math.max(0, previous - msg.tick()) * step;
                double to = msg.from() + Math.max(0, now - msg.tick()) * step;
                if (previous + 1 == now && previous >= msg.tick()) {
                    for (Key key : motion.sounds().keys()) {
                        boolean crossed = DoorTimeline.reached(from, to, key.progress(),
                                previous == msg.tick() && msg.playStart());
                        if (crossed) queue(level, entry.getKey(), motion, key.progress(), key.sound());
                    }
                }
                return msg.opening() ? to >= 1 : to <= 0;
            });
        }
        batch.flush(now, Runnable::run);
        queued.clear();
    }

    private static void queue(Level level, Source source, Motion motion, float key, DoorSound sound) {
        var player = Minecraft.getInstance().player;
        if (player == null || sound.isSilent() || sound.pending()) return;
        var msg = motion.event();
        var pos = msg.port();
        double distance = player.getEyePosition().distanceToSqr(DoorRange.worldCenter(level, pos.getCenter()));
        queued.put(source, motion);
        float groupFrame = key == msg.from() && msg.playStart() && (msg.opening() || sound.isCustom()) ? -1 : key;
        batch.offer(motion.sounds().definition(), msg.tick(), msg.opening(), groupFrame, sound, distance, level.getGameTime(), () -> {
            if (motion.placed().owner.isRemoved() || queued.get(source) != motion) return;
            if (key < 0) DoorSoundPlayer.playAction(level, pos, sound, msg.opening(), source);
            else DoorSoundPlayer.playCue(level, pos, sound);
        });
    }

    private static void useWorld(Level level) {
        if (world == level) return;
        world = level;
        active.clear(); queued.clear(); presets.clear(); sources.clear();
        batch = new DoorSoundBatch<>();
        lastTick = level == null ? 0 : level.getGameTime();
    }
}
