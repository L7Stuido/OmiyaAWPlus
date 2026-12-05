package jp.omiyalab.omiyadoors.client.sound;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.Consumer;
import jp.omiyalab.omiyadoors.animation.DoorDefinition;
import jp.omiyalab.omiyadoors.animation.DoorSound;
import net.minecraft.nbt.CompoundTag;

/** One audible source per matching cue and action tick for this listener. */
public final class DoorSoundBatch<T> {
    private record Cue(CompoundTag definition, long start, boolean opening, float keyframe,
                       String soundHash, float volume, float pitch) {}
    private record Source<T>(double distanceSquared, long queuedAt, int duration, T value) {}

    private final Map<DoorDefinition, CompoundTag> definitions = new WeakHashMap<>();
    private final Map<Cue, Source<T>> nearest = new LinkedHashMap<>();
    private final Map<Cue, Long> played = new HashMap<>();

    public void offer(DoorDefinition definition, long start, boolean opening, float keyframe,
               DoorSound sound, double distanceSquared, long now, T value) {
        double range = 16.0 * Math.max(1.0F, sound.volume());
        if (sound.volume() <= 0 || distanceSquared >= range * range) return;
        var cue = new Cue(definitions.computeIfAbsent(definition, DoorDefinition::saveCompact),
            start, opening, keyframe, sound.hash(), sound.volume(), sound.pitch());
        if (played.containsKey(cue)) return;
        var old = nearest.get(cue);
        if (old == null || distanceSquared < old.distanceSquared()) {
            nearest.put(cue, new Source<>(distanceSquared, now, definition.durationTicks(), value));
        }
    }

    public void flush(long now, Consumer<T> play) {
        played.values().removeIf(expiry -> expiry < now);
        nearest.forEach((cue, source) -> {
            if (now < source.queuedAt() || now - source.queuedAt() > 1) return;
            // Other doors in the same action can be delivered later in its animation.
            played.put(cue, now + source.duration());
            play.accept(source.value());
        });
        nearest.clear();
    }
}
