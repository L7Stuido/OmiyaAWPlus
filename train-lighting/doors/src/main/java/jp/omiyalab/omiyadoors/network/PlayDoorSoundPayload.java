package jp.omiyalab.omiyadoors.network;

import jp.omiyalab.omiyadoors.OmiyaDoors;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/** Server cue: clients start local open/close animation and play sound. */
public record PlayDoorSoundPayload(BlockPos pos, boolean opening) implements CustomPacketPayload {
    public static final Type<PlayDoorSoundPayload> TYPE = new Type<>(
        ResourceLocation.fromNamespaceAndPath(OmiyaDoors.MOD_ID, "play_door_sound"));
    public static final StreamCodec<RegistryFriendlyByteBuf, PlayDoorSoundPayload> STREAM_CODEC =
        StreamCodec.ofMember(PlayDoorSoundPayload::write, PlayDoorSoundPayload::read);

    public PlayDoorSoundPayload {
        pos = pos == null ? BlockPos.ZERO : pos.immutable();
    }

    private void write(RegistryFriendlyByteBuf buffer) {
        buffer.writeBlockPos(pos);
        buffer.writeBoolean(opening);
    }

    private static PlayDoorSoundPayload read(RegistryFriendlyByteBuf buffer) {
        return new PlayDoorSoundPayload(buffer.readBlockPos(), buffer.readBoolean());
    }

    public static void handle(PlayDoorSoundPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            DoorNetwork.runClient("playSound", PlayDoorSoundPayload.class, payload);
        });
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
