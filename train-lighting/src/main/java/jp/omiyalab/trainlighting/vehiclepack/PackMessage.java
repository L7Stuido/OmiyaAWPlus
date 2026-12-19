package jp.omiyalab.trainlighting.vehiclepack;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

import java.io.IOException;
import java.util.UUID;

@EventBusSubscriber(modid = "omiya_train_lighting", bus = EventBusSubscriber.Bus.MOD)
public record PackMessage(Op op, UUID transfer, String hash, int file, int offset, String notice, byte[] data)
        implements CustomPacketPayload {
    static final int CHUNK = 24 * 1024;
    static final Type<PackMessage> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath("omiya_train_lighting", "vehicle_pack"));

    enum Op { PUBLISH, ANNOUNCE, NEED, CHUNK, PUBLISHED, REUSED, ERROR }

    static PackMessage header(Op op, UUID transfer, PackIndex index, String label) throws IOException {
        return new PackMessage(op, transfer, index.hash(), 0, 0, label, index.encode());
    }

    PackIndex index() throws IOException {
        var index = PackIndex.decode(data);
        if (!index.hash().equals(hash)) throw new IOException("清单版本不符");
        return index;
    }

    static PackMessage error(UUID transfer, String hash, String detail) {
        return new PackMessage(Op.ERROR, transfer, hash, 0, 0,
                detail.substring(0, Math.min(240, detail.length())), new byte[0]);
    }

    @Override public Type<PackMessage> type() { return TYPE; }

    private void write(RegistryFriendlyByteBuf buffer) {
        buffer.writeEnum(op);
        buffer.writeUUID(transfer);
        buffer.writeUtf(hash, 64);
        buffer.writeVarInt(file);
        buffer.writeVarInt(offset);
        buffer.writeUtf(notice, 256);
        buffer.writeByteArray(data);
    }

    private static PackMessage read(RegistryFriendlyByteBuf buffer) {
        return new PackMessage(buffer.readEnum(Op.class), buffer.readUUID(), buffer.readUtf(64),
                buffer.readVarInt(), buffer.readVarInt(), buffer.readUtf(256), buffer.readByteArray(CHUNK));
    }

    @SubscribeEvent
    public static void register(RegisterPayloadHandlersEvent event) {
        event.registrar("1").optional().playBidirectional(TYPE, StreamCodec.ofMember(PackMessage::write, PackMessage::read),
                (message, context) -> context.enqueueWork(() -> {
                    if (context.player() instanceof ServerPlayer player) VehiclePackServer.receive(player, message);
                    else VehiclePackClient.receive(message);
                }));
    }
}
