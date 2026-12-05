package moe.plushie.armourers_workshop.core.skin.door;

import moe.plushie.armourers_workshop.core.blockentity.SkinnableBlockEntity;
import moe.plushie.armourers_workshop.core.skin.Skin;
import moe.plushie.armourers_workshop.core.skin.SkinDescriptor;
import moe.plushie.armourers_workshop.core.skin.SkinLoader;
import moe.plushie.armourers_workshop.core.skin.property.SkinProperties;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.TagParser;

import java.util.ArrayList;
import java.util.List;

/** Configured skin variants keep AW descriptors usable for pick-block, library, blueprint and vehicle-pack saves. */
public final class IntegratedDoorSnapshot {
    // At most three bytes per UTF-16 code unit, including modified UTF used by NBT.
    private static final int CHARS_PER_PART = 16000;

    private IntegratedDoorSnapshot() {}

    public static Object encodedConfig(String json) {
        if (json.length() <= CHARS_PER_PART) return json;
        var parts = new ArrayList<String>();
        int start = 0;
        while (start < json.length()) {
            int end = Math.min(json.length(), start + CHARS_PER_PART);
            if (end < json.length() && Character.isHighSurrogate(json.charAt(end - 1))) end--;
            parts.add(json.substring(start, end));
            start = end;
        }
        return List.copyOf(parts);
    }

    public static String readConfig(SkinProperties properties) {
        if (properties == null) return "";
        Object raw = properties.get(IntegratedDoorCatalog.CONFIG);
        if (raw instanceof SkinProperties nested) return nested.serializeNBT().toString();
        if (raw instanceof String single) return single;
        if (!(raw instanceof List<?> parts)) return "";
        var result = new StringBuilder();
        for (Object part : parts) {
            if (!(part instanceof String text)) return "";
            result.append(text);
        }
        return result.toString();
    }

    public static void writeConfig(SkinProperties properties, String json) {
        if (json.isEmpty()) properties.remove(IntegratedDoorCatalog.CONFIG);
        else properties.put(IntegratedDoorCatalog.CONFIG, encodedConfig(json));
    }

    public static CompoundTag readTag(SkinProperties properties) {
        if (properties == null) return new CompoundTag();
        if (properties.get(IntegratedDoorCatalog.CONFIG) instanceof SkinProperties nested) return nested.serializeNBT();
        String text = readConfig(properties);
        if (text.isEmpty()) return new CompoundTag();
        try {
            return TagParser.parseTag(text);
        } catch (com.mojang.brigadier.exceptions.CommandSyntaxException invalid) {
            throw new IllegalArgumentException("Invalid vehicle door configuration", invalid);
        }
    }

    public static void importDefaults(moe.plushie.armourers_workshop.core.skin.serializer.document.SkinDocument document, Skin skin) {
        String key = IntegratedDoorCatalog.CONFIG;
        if (document.properties().containsKey(key) || !skin.properties().containsKey(key)) return;
        var property = moe.plushie.armourers_workshop.core.skin.property.SkinProperty.<Object>normal(key, "");
        document.put(property, skin.properties().get(key));
    }

    public static boolean save(SkinnableBlockEntity parent, CompoundTag config) {
        return save(parent, config.toString());
    }

    public static Skin copyWithConfig(Skin original, String json) {
        var properties = original.properties().copy();
        writeConfig(properties, json);
        return new Skin.Builder(original.type()).version(original.fileVersion())
                .settings(original.settings().copy()).properties(properties).parts(original.parts())
                .animations(original.animations()).blobs(original.blobs()).paintData(original.paintData())
                .previewData(original.previewData()).build();
    }

    public static boolean save(SkinnableBlockEntity parent, String json) {
        if (parent == null || !parent.isParent() || parent.getLevel() == null || parent.getLevel().isClientSide())
            return false;
        var previous = parent.getSkin();
        var instance = parent.getProperties();
        if (previous.isEmpty() || instance == null) return false;
        var loader = SkinLoader.getInstance();
        var skin = loader.loadSkin(previous.identifier());
        if (skin == null) return false;
        if (!readConfig(skin.properties()).equals(json)) {
            var variant = copyWithConfig(skin, json);
            // Passing a database ID would instruct SkinLoader to reuse the existing skin verbatim.
            String identifier = loader.saveSkin("", variant);
            if (identifier == null || identifier.isEmpty()) return false;
            parent.setSkin(new SkinDescriptor(identifier, previous.type(), previous.options(), previous.paintScheme()));
            skin = variant;
        }
        // The variant is authoritative, including embedded audio. Chunk/blueprint block data only needs its ID.
        instance.remove(IntegratedDoorCatalog.CONFIG);
        if (parent instanceof IntegratedDoorEndpoint endpoint) endpoint.doorConfigurationSaved(skin);
        parent.updateBlockStates();
        return true;
    }
}
