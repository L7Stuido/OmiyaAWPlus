package moe.plushie.armourers_workshop.core.skin.door;

import jp.omiyalab.omiyadoors.animation.ContentHash;
import jp.omiyalab.omiyadoors.animation.DoorSound;
import jp.omiyalab.omiyadoors.animation.SoundPayload;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import java.util.Base64;

/** Keeps custom OGG bytes self-contained in a saved skin. All clips referencing one hash share one blob. */
public final class IntegratedDoorAudio {
    private IntegratedDoorAudio() {}

    public static void store(CompoundTag config, DoorSound sound) {
        byte[] data = sound.data();
        if (data.length == 0) return;
        String hash = sound.hash();
        var assets = config.getCompound("sounds");
        if (!assets.contains(hash)) {
            var entries = new ListTag();
            String encoded = Base64.getEncoder().encodeToString(data);
            for (int i=0; i<encoded.length(); i+=12000)
                entries.add(StringTag.valueOf(encoded.substring(i, Math.min(i+12000,encoded.length()))));
            assets.put(hash, entries);
            config.put("sounds",assets);
        }
    }

    public static DoorSound resolve(CompoundTag config, CompoundTag cue) {
        var sound = DoorSound.load(cue);
        if (!sound.pending()) return sound;
        var chunks = config.getCompound("sounds").getList(sound.hash(), Tag.TAG_STRING);
        int max = ((SoundPayload.MAX_COMPRESSED_BYTES + 2) / 3) * 4;
        var encoded = new StringBuilder();
        for (Tag chunk : chunks) {
            String part = chunk.getAsString();
            if (part.length() > max - encoded.length()) return DoorSound.SILENT;
            encoded.append(part);
        }
        try {
            byte[] bytes = Base64.getDecoder().decode(encoded.toString());
            if (!sound.hash().equals(ContentHash.of(bytes)) || !SoundPayload.isValid(bytes)) return DoorSound.SILENT;
            return sound.withData(bytes);
        } catch (IllegalArgumentException invalid) {
            return DoorSound.SILENT;
        }
    }
}
