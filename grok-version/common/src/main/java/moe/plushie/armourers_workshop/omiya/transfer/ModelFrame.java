package moe.plushie.armourers_workshop.omiya.transfer;

import moe.plushie.armourers_workshop.init.ModConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import java.util.UUID;

@EventBusSubscriber(modid = ModConstants.MOD_ID, bus = EventBusSubscriber.Bus.MOD)
public record ModelFrame(Kind kind, UUID id, int offset, BlockPos pos, String name, byte[] data) implements CustomPacketPayload {
    public static final int CHUNK = 24 * 1024;
    public static final int WINDOW = 8 * CHUNK;
    static final byte[] EMPTY = new byte[0];
    public static final Type<ModelFrame> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(ModConstants.MOD_ID, "model_transfer"));
    public static final StreamCodec<RegistryFriendlyByteBuf, ModelFrame> CODEC = StreamCodec.ofMember(ModelFrame::write, ModelFrame::read);
    public enum Kind { OPEN, DATA, ACK, DONE, FAIL, CANCEL, REJECT }

    static ModelFrame signal(Kind kind, UUID id, int offset, String detail) {
        return new ModelFrame(kind, id, offset, BlockPos.ZERO, detail, EMPTY);
    }

    private void write(RegistryFriendlyByteBuf out) {
        out.writeEnum(kind);
        out.writeUUID(id);
        out.writeVarInt(offset);
        switch (kind) {
            case OPEN -> {
                out.writeBlockPos(pos);
                out.writeUtf(name, 1024);
                out.writeByteArray(data);
            }
            case DATA -> out.writeByteArray(data);
            case FAIL -> out.writeUtf(name, 160);
            case REJECT -> out.writeUtf(name, 1024);
        }
    }

    private static ModelFrame read(RegistryFriendlyByteBuf in) {
        Kind kind = in.readEnum(Kind.class);
        UUID id = in.readUUID();
        int offset = in.readVarInt();
        return switch (kind) {
            case OPEN -> new ModelFrame(kind, id, offset, in.readBlockPos(), in.readUtf(1024), in.readByteArray(32));
            case DATA -> new ModelFrame(kind, id, offset, BlockPos.ZERO, "", in.readByteArray(CHUNK));
            case FAIL -> signal(kind, id, offset, in.readUtf(160));
            case REJECT -> signal(kind, id, offset, in.readUtf(1024));
            default -> signal(kind, id, offset, "");
        };
    }

    @Override public Type<ModelFrame> type() { return TYPE; }

    @SubscribeEvent
    public static void register(RegisterPayloadHandlersEvent event) {
        event.registrar("1").optional().playBidirectional(TYPE, CODEC, (packet, context) ->
            context.enqueueWork(() -> ModelTransfers.receive(context.player(), context.connection(), context::reply, packet)));
    }
}
