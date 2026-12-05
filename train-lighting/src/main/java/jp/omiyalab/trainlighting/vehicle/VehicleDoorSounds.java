package jp.omiyalab.trainlighting.vehicle;

import jp.omiyalab.omiyadoors.block.DoorRange;
import moe.plushie.armourers_workshop.core.blockentity.SkinnableBlockEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.registration.NetworkRegistry;

/** Sent only for a new action, reversal, pinch or resumption. Loading a vehicle never replays old cues. */
public record VehicleDoorSounds(BlockPos parent, BlockPos port, String door, long tick, float from, boolean opening,
                                boolean paused, boolean playStart) implements CustomPacketPayload {
    public static final Type<VehicleDoorSounds> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath("omiya_train_lighting", "vehicle_door_sound"));
    public static final StreamCodec<RegistryFriendlyByteBuf,VehicleDoorSounds> CODEC =
            StreamCodec.ofMember(VehicleDoorSounds::write, b -> new VehicleDoorSounds(b.readBlockPos(), b.readBlockPos(),
                    b.readUtf(128), b.readVarLong(), b.readFloat(), b.readBoolean(), b.readBoolean(), b.readBoolean()));

    private void write(RegistryFriendlyByteBuf buf) {
        buf.writeBlockPos(parent); buf.writeBlockPos(port); buf.writeUtf(door,128); buf.writeVarLong(tick);
        buf.writeFloat(from); buf.writeBoolean(opening); buf.writeBoolean(paused); buf.writeBoolean(playStart);
    }

    public static void register(RegisterPayloadHandlersEvent event) {
        event.registrar("1").optional().playToClient(TYPE, CODEC, (sound, ctx) ->
                ctx.enqueueWork(() -> VehicleDoorSoundClient.receive(sound)));
    }

    public static void changed(SkinnableBlockEntity parent, String doorId, long startTick, double progress,
                               boolean opening, boolean paused, boolean playStart) {
        if (!(parent.getLevel() instanceof ServerLevel level)) return;
        var doors = PlacedDoors.at(level, parent.getBlockPos());
        if (doors == null) return;
        var offset = doors.model.ports(SkinnableBlockEntity.getRotations(parent.getBlockState())).get(doorId);
        if (offset == null) return;
        var pos = parent.getBlockPos().offset(offset);
        var message = new VehicleDoorSounds(parent.getBlockPos(), pos, doorId, startTick, (float)progress,
                opening, paused, playStart);
        var center = DoorRange.worldCenter(level, pos.getCenter());
        for (var player : level.players()) {
            if (DoorRange.contains(player.getEyePosition(), center) && NetworkRegistry.hasChannel(player.connection, TYPE.id()))
                PacketDistributor.sendToPlayer(player, message);
        }
    }

    @Override public Type<VehicleDoorSounds> type() { return TYPE; }
}
