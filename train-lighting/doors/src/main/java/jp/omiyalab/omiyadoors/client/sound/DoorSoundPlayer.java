package jp.omiyalab.omiyadoors.client.sound;

import java.util.Map;
import java.util.WeakHashMap;
import jp.omiyalab.omiyadoors.animation.DoorDefinition;
import jp.omiyalab.omiyadoors.animation.DoorSound;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

public final class DoorSoundPlayer {
    private static final Map<Object, SoundInstance> PLAYING = new WeakHashMap<>();

    private DoorSoundPlayer() {}

    static void clear() {
        PLAYING.clear();
    }

    public static void stop(Object source) {
        SoundInstance previous = PLAYING.remove(source);
        if (previous != null) Minecraft.getInstance().getSoundManager().stop(previous);
    }

    public static void play(Level level, Vec3 pos, DoorDefinition definition, boolean opening) {
        if (pos == null) return;
        play(level, BlockPos.containing(pos), definition, opening);
    }

    public static void play(Level level, BlockPos pos, DoorDefinition definition, boolean opening) {
        if (level == null || pos == null || definition == null) return;
        playAction(level, pos, opening ? definition.openSound() : definition.closeSound(), opening, pos);
    }

    public static void playAction(Level level, BlockPos pos, DoorSound sound, boolean opening, Object source) {
        playCue(level, pos, sound, opening ? SoundEvents.IRON_DOOR_OPEN : SoundEvents.IRON_DOOR_CLOSE, source);
    }

    public static void playCue(Level level, BlockPos pos, DoorSound sound) {
        playCue(level, pos, sound, SoundEvents.IRON_DOOR_OPEN, null);
    }

    private static void playCue(Level level, BlockPos pos, DoorSound sound, net.minecraft.sounds.SoundEvent vanilla,
                                Object source) {
        if (level == null || pos == null || sound == null || sound.isSilent()) return;
        Minecraft minecraft = Minecraft.getInstance();
        if (source != null) stop(source);
        ResourceLocation custom = DoorSoundCache.location(sound);
        if (custom != null && minecraft.getSoundManager() != null) {
            ImportedOggSoundInstance instance = new ImportedOggSoundInstance(pos, custom, sound);
            if (source != null) PLAYING.put(source, instance);
            minecraft.getSoundManager().play(instance);
            return;
        }
        level.playLocalSound(pos, vanilla, SoundSource.BLOCKS, sound.volume(), sound.pitch(), false);
    }
}
