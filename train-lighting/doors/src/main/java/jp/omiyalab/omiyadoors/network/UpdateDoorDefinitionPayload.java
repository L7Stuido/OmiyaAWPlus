package jp.omiyalab.omiyadoors.network;

import jp.omiyalab.omiyadoors.OmiyaDoors;
import jp.omiyalab.omiyadoors.animation.DoorDefinition;
import jp.omiyalab.omiyadoors.animation.ModelPayload;
import jp.omiyalab.omiyadoors.animation.SoundPayload;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.Tag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/** Client editor submission; the server validates reach, size and all numeric bounds. */
public record UpdateDoorDefinitionPayload(BlockPos pos, CompoundTag definitionTag)
    implements CustomPacketPayload {
    private static final long MAX_NBT_BYTES = ModelPayload.MAX_COMPRESSED_BYTES
        + SoundPayload.MAX_COMPRESSED_BYTES * 2L + 512L * 1024L;
    public static final Type<UpdateDoorDefinitionPayload> TYPE = new Type<>(
        ResourceLocation.fromNamespaceAndPath(OmiyaDoors.MOD_ID, "update_door_definition"));
    public static final StreamCodec<RegistryFriendlyByteBuf, UpdateDoorDefinitionPayload> STREAM_CODEC =
        StreamCodec.ofMember(UpdateDoorDefinitionPayload::write, UpdateDoorDefinitionPayload::read);

    public UpdateDoorDefinitionPayload {
        pos = pos == null ? BlockPos.ZERO : pos.immutable();
        definitionTag = definitionTag == null ? new CompoundTag() : definitionTag.copy();
    }

    public UpdateDoorDefinitionPayload(BlockPos pos, DoorDefinition definition) {
        this(pos, definition == null ? DoorDefinition.DEFAULT.save() : definition.save());
    }

    private void write(RegistryFriendlyByteBuf buffer) {
        buffer.writeBlockPos(pos);
        buffer.writeNbt(definitionTag);
    }

    private static UpdateDoorDefinitionPayload read(RegistryFriendlyByteBuf buffer) {
        BlockPos pos = buffer.readBlockPos();
        Tag tag = buffer.readNbt(NbtAccounter.create(MAX_NBT_BYTES));
        return new UpdateDoorDefinitionPayload(pos, tag instanceof CompoundTag compound ? compound : new CompoundTag());
    }

    public static void handle(UpdateDoorDefinitionPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)) return;
            DoorEditRequest.apply(player, payload.pos, payload.definitionTag);
        });
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
