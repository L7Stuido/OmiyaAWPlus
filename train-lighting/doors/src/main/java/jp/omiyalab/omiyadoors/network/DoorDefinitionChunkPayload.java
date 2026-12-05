package jp.omiyalab.omiyadoors.network;

import java.util.UUID;
import jp.omiyalab.omiyadoors.OmiyaDoors;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.handling.IPayloadContext;

public record DoorDefinitionChunkPayload(BlockPos pos, UUID uploadId, int index, int total, byte[] data)
    implements CustomPacketPayload {
    public static final Type<DoorDefinitionChunkPayload> TYPE = new Type<>(
        ResourceLocation.fromNamespaceAndPath(OmiyaDoors.MOD_ID, "door_definition_chunk"));
    public static final StreamCodec<RegistryFriendlyByteBuf, DoorDefinitionChunkPayload> STREAM_CODEC =
        StreamCodec.ofMember(DoorDefinitionChunkPayload::write, DoorDefinitionChunkPayload::read);

    public DoorDefinitionChunkPayload {
        pos = pos == null ? BlockPos.ZERO : pos.immutable();
        uploadId = uploadId == null ? new UUID(0L, 0L) : uploadId;
        index = Math.max(0, index);
        total = Math.max(1, total);
        data = data == null ? new byte[0] : data;
    }

    private void write(RegistryFriendlyByteBuf buffer) {
        buffer.writeBlockPos(pos);
        buffer.writeUUID(uploadId);
        buffer.writeVarInt(index);
        buffer.writeVarInt(total);
        buffer.writeByteArray(data);
    }

    private static DoorDefinitionChunkPayload read(RegistryFriendlyByteBuf buffer) {
        return new DoorDefinitionChunkPayload(buffer.readBlockPos(), buffer.readUUID(),
            buffer.readVarInt(), buffer.readVarInt(), buffer.readByteArray(DoorDefinitionUpload.CHUNK_BYTES));
    }

    public static void handle(DoorDefinitionChunkPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (context.player() instanceof ServerPlayer player) {
                DoorDefinitionUpload.accept(player, payload);
            }
        });
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
