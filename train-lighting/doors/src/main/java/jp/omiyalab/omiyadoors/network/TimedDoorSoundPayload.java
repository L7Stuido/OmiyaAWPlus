package jp.omiyalab.omiyadoors.network;

import jp.omiyalab.omiyadoors.OmiyaDoors;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/** Optional extension to the original position/direction cue, negotiated per player. */
public record TimedDoorSoundPayload(BlockPos pos, boolean opening, long start, float from)
        implements CustomPacketPayload {
    public static final Type<TimedDoorSoundPayload> TYPE = new Type<>(
        ResourceLocation.fromNamespaceAndPath(OmiyaDoors.MOD_ID, "timed_door_sound"));
    public static final StreamCodec<RegistryFriendlyByteBuf, TimedDoorSoundPayload> STREAM_CODEC =
        StreamCodec.ofMember(TimedDoorSoundPayload::write, buffer -> new TimedDoorSoundPayload(
            buffer.readBlockPos(), buffer.readBoolean(), buffer.readVarLong(), buffer.readFloat()));

    private void write(RegistryFriendlyByteBuf buffer) {
        buffer.writeBlockPos(pos);
        buffer.writeBoolean(opening);
        buffer.writeVarLong(start);
        buffer.writeFloat(from);
    }

    public boolean finishedAt(long now, int duration) {
        return now - start >= duration;
    }

    public static void handle(TimedDoorSoundPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> DoorNetwork.runClient("playSound", TimedDoorSoundPayload.class, payload));
    }

    @Override public Type<TimedDoorSoundPayload> type() { return TYPE; }
}
