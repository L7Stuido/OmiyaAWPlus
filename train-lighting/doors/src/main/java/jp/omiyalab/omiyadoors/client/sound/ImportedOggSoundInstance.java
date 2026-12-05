package jp.omiyalab.omiyadoors.client.sound;

import java.io.ByteArrayInputStream;
import java.util.concurrent.CompletableFuture;
import jp.omiyalab.omiyadoors.animation.DoorSound;
import net.minecraft.Util;
import net.minecraft.client.resources.sounds.Sound;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.AudioStream;
import net.minecraft.client.sounds.JOrbisAudioStream;
import net.minecraft.client.sounds.SoundBufferLibrary;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.client.sounds.WeighedSoundEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.valueproviders.ConstantFloat;
import org.jetbrains.annotations.Nullable;

public final class ImportedOggSoundInstance implements SoundInstance {
    private final ResourceLocation location;
    private final DoorSound sound;
    private final double x;
    private final double y;
    private final double z;
    private Sound resolved;

    public ImportedOggSoundInstance(BlockPos pos, ResourceLocation location, DoorSound sound) {
        this.location = location;
        this.sound = sound;
        this.x = pos.getX() + 0.5D;
        this.y = pos.getY() + 0.5D;
        this.z = pos.getZ() + 0.5D;
    }

    @Override
    public ResourceLocation getLocation() {
        return location;
    }

    @Override
    public @Nullable WeighedSoundEvents resolve(SoundManager manager) {
        WeighedSoundEvents events = new WeighedSoundEvents(location, null);
        resolved = new Sound(location, ConstantFloat.of(1.0F), ConstantFloat.of(1.0F), 1,
            Sound.Type.FILE, true, false, 16);
        events.addSound(resolved);
        return events;
    }

    @Override
    public Sound getSound() {
        return resolved;
    }

    @Override
    public SoundSource getSource() {
        return SoundSource.BLOCKS;
    }

    @Override
    public boolean isLooping() {
        return false;
    }

    @Override
    public boolean isRelative() {
        return false;
    }

    @Override
    public int getDelay() {
        return 0;
    }

    @Override
    public float getVolume() {
        return sound.volume();
    }

    @Override
    public float getPitch() {
        return sound.pitch();
    }

    @Override
    public double getX() {
        return x;
    }

    @Override
    public double getY() {
        return y;
    }

    @Override
    public double getZ() {
        return z;
    }

    @Override
    public SoundInstance.Attenuation getAttenuation() {
        return SoundInstance.Attenuation.LINEAR;
    }

    @Override
    public CompletableFuture<AudioStream> getStream(SoundBufferLibrary soundBuffers, Sound resolvedSound, boolean looping) {
        byte[] ogg = DoorSoundCache.ogg(location);
        if (ogg == null) return SoundInstance.super.getStream(soundBuffers, resolvedSound, looping);
        return CompletableFuture.supplyAsync(() -> {
            try {
                return new JOrbisAudioStream(new ByteArrayInputStream(ogg));
            } catch (Exception exception) {
                throw new java.util.concurrent.CompletionException(exception);
            }
        }, Util.nonCriticalIoPool());
    }
}
