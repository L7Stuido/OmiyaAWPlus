package jp.omiyalab.omiyadoors.network;

import java.util.UUID;
import jp.omiyalab.omiyadoors.OmiyaDoors;
import jp.omiyalab.omiyadoors.animation.ContentHash;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.handling.IPayloadContext;

public record DoorAssetChunkPayload(BlockPos pos, String hash, UUID transferId, int index, int total, byte[] data)
    implements CustomPacketPayload {
    public static final Type<DoorAssetChunkPayload> TYPE = new Type<>(
        ResourceLocation.fromNamespaceAndPath(OmiyaDoors.MOD_ID, "door_asset_chunk"));
    public static final StreamCodec<RegistryFriendlyByteBuf, DoorAssetChunkPayload> STREAM_CODEC =
        StreamCodec.ofMember(DoorAssetChunkPayload::write, DoorAssetChunkPayload::read);

    public DoorAssetChunkPayload {
        pos = pos == null ? BlockPos.ZERO : pos.immutable();
        hash = ContentHash.valid(hash) ? hash : "";
        transferId = transferId == null ? new UUID(0L, 0L) : transferId;
        index = Math.max(0, index);
        total = Math.max(1, total);
        data = data == null ? new byte[0] : data;
    }

    private void write(RegistryFriendlyByteBuf buffer) {
        buffer.writeBlockPos(pos);
        buffer.writeUtf(hash, 64);
        buffer.writeUUID(transferId);
        buffer.writeVarInt(index);
        buffer.writeVarInt(total);
        buffer.writeByteArray(data);
    }

    private static DoorAssetChunkPayload read(RegistryFriendlyByteBuf buffer) {
        return new DoorAssetChunkPayload(buffer.readBlockPos(), buffer.readUtf(64), buffer.readUUID(),
            buffer.readVarInt(), buffer.readVarInt(), buffer.readByteArray(DoorDefinitionUpload.CHUNK_BYTES));
    }

    public static void handle(DoorAssetChunkPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            DoorNetwork.runClient("acceptAsset", DoorAssetChunkPayload.class, payload);
        });
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
