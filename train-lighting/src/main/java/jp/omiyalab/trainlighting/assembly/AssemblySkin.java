package jp.omiyalab.trainlighting.assembly;

import dev.rew1nd.sableschematicapi.api.blueprint.*;
import moe.plushie.armourers_workshop.core.skin.SkinLoader;
import moe.plushie.armourers_workshop.core.skin.SkinTypes;
import moe.plushie.armourers_workshop.core.skin.serializer.SkinSerializer;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.level.block.entity.BlockEntity;

import java.io.ByteArrayInputStream;
import java.io.IOException;

/** Restore the skin in the destination world's database before the AW parent reads its descriptor. */
public final class AssemblySkin implements SableBlueprintBlockMapper {
    static final String CONTENT = "OmiyaAssemblySkin";
    static final int LIMIT = 50 * 1024 * 1024;
    private final SableBlueprintBlockMapper previous;

    private AssemblySkin(SableBlueprintBlockMapper previous) {
        this.previous = previous;
    }

    public static void register() {
        var type = BuiltInRegistries.BLOCK_ENTITY_TYPE.getOptional(ResourceLocation.parse("armourers_workshop:skinnable")).orElseThrow();
        var mapper = SableBlueprintMapperRegistry.get(type);
        if (!(mapper instanceof AssemblySkin)) SableBlueprintMapperRegistry.register(type, new AssemblySkin(mapper));
        if (net.neoforged.fml.ModList.get().isLoaded("railbrakes"))
            SableBlueprintEventRegistry.register(new BrakeCoupling());
    }

    @Override
    public CompoundTag save(BlueprintBlockSaveContext context, CompoundTag original) {
        return previous == null ? original : previous.save(context, original);
    }

    @Override
    public void beforeLoadBlockEntity(BlueprintBlockPlaceContext context, CompoundTag tag) {
        if (previous != null) previous.beforeLoadBlockEntity(context, tag);
        if (tag == null || !tag.contains(CONTENT, Tag.TAG_BYTE_ARRAY)) return;
        var data = tag.getByteArray(CONTENT);
        tag.remove(CONTENT);
        if (data.length == 0 || data.length > LIMIT || !tag.contains("Skin", Tag.TAG_COMPOUND))
            throw new IllegalArgumentException("单节装配车体数据损坏");
        try {
            var skin = SkinSerializer.readFromStream(null, new ByteArrayInputStream(data));
            if (skin == null || skin.type() != SkinTypes.BLOCK) throw new IOException("需要方块时装");
            CabInstruments.restore(context.level().getServer(),tag);
            var id = SkinLoader.getInstance().saveSkin("", skin);
            if (id.isEmpty()) throw new IOException("车体入库失败");
            tag.getCompound("Skin").putString("Identifier", id);
            if (tag.getCompound("components").contains("armourers_workshop:skin"))
                tag.getCompound("components").getCompound("armourers_workshop:skin").putString("Identifier", id);
        } catch (IOException e) {
            throw new IllegalStateException("单节装配车体读取失败", e);
        }
    }

    @Override
    public void afterLoadBlockEntity(BlueprintBlockPlaceContext context, BlockEntity loaded, CompoundTag tag) {
        if (previous != null) previous.afterLoadBlockEntity(context, loaded, tag);
    }
}
