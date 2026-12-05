package jp.omiyalab.omiyadoors.network;

import java.util.ArrayList;
import java.util.List;
import jp.omiyalab.omiyadoors.OmiyaDoors;
import jp.omiyalab.omiyadoors.animation.ContentHash;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.handling.IPayloadContext;

public record DoorAssetRequestPayload(BlockPos pos, List<String> hashes) implements CustomPacketPayload {
    public static final int MAX_HASHES = 32;
    public static final Type<DoorAssetRequestPayload> TYPE = new Type<>(
        ResourceLocation.fromNamespaceAndPath(OmiyaDoors.MOD_ID, "door_asset_request"));
    public static final StreamCodec<RegistryFriendlyByteBuf, DoorAssetRequestPayload> STREAM_CODEC =
        StreamCodec.ofMember(DoorAssetRequestPayload::write, DoorAssetRequestPayload::read);

    public DoorAssetRequestPayload {
        pos = pos == null ? BlockPos.ZERO : pos.immutable();
        List<String> clean = new ArrayList<>();
        if (hashes != null) {
            for (String hash : hashes) {
                if (ContentHash.valid(hash) && clean.size() < MAX_HASHES && !clean.contains(hash)) clean.add(hash);
            }
        }
        hashes = List.copyOf(clean);
    }

    private void write(RegistryFriendlyByteBuf buffer) {
        buffer.writeBlockPos(pos);
        buffer.writeVarInt(hashes.size());
        for (String hash : hashes) buffer.writeUtf(hash, 64);
    }

    private static DoorAssetRequestPayload read(RegistryFriendlyByteBuf buffer) {
        BlockPos pos = buffer.readBlockPos();
        int count = Math.min(MAX_HASHES, Math.max(0, buffer.readVarInt()));
        List<String> hashes = new ArrayList<>(count);
        for (int i = 0; i < count; i++) hashes.add(buffer.readUtf(64));
        return new DoorAssetRequestPayload(pos, hashes);
    }

    public static void handle(DoorAssetRequestPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (context.player() instanceof ServerPlayer player) DoorAssetSync.serve(player, payload);
        });
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
