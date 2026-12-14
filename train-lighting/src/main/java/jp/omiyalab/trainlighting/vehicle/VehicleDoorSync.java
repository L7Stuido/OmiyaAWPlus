package jp.omiyalab.trainlighting.vehicle;

import moe.plushie.armourers_workshop.core.blockentity.SkinnableBlockEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.registration.NetworkRegistry;

/** A time anchor for doors in this vehicle. Skin geometry and audio never travel with motion changes. */
public record VehicleDoorSync(BlockPos parent, String skin, long tick, CompoundTag motion) implements CustomPacketPayload {
    private static volatile long clientTicks;

    static void advanceClientTick() { clientTicks++; }

    public static long animationTick(net.minecraft.world.level.Level level) {
        return level.isClientSide ? clientTicks : level.getGameTime();
    }
    private static final Type<VehicleDoorSync> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath("omiya_train_lighting", "vehicle_door_motion"));

    public static void register(RegisterPayloadHandlersEvent event) {
        var codec = StreamCodec.<RegistryFriendlyByteBuf,VehicleDoorSync>ofMember((m, b) -> {
            b.writeBlockPos(m.parent); b.writeUtf(m.skin, 1024); b.writeVarLong(m.tick); b.writeNbt(m.motion);
        }, b -> new VehicleDoorSync(b.readBlockPos(), b.readUtf(1024), b.readVarLong(), b.readNbt()));
        event.registrar("1").optional().playToClient(TYPE, codec, (message, context) -> context.enqueueWork(() -> {
            var level = context.player().level();
            if (message.motion != null && level.getBlockEntity(message.parent) instanceof SkinnableBlockEntity owner
                    && owner.isParent() && owner.getSkin().identifier().equals(message.skin) && owner instanceof PlacedDoors.Holder holder)
                holder.omiya$receiveMotion(message.tick, message.motion);
        }));
    }

    static void send(PlacedDoors doors) {
        var owner = doors.owner;
        if (!(owner.getLevel() instanceof ServerLevel level)) return;
        long now = level.getGameTime();
        var pos = owner.getBlockPos();
        var message = new VehicleDoorSync(pos, owner.getSkin().identifier(), now, doors.motionSample(now));
        for (var player : level.getChunkSource().chunkMap.getPlayers(new ChunkPos(pos), false)) {
            if (NetworkRegistry.hasChannel(player.connection, TYPE.id()))
                PacketDistributor.sendToPlayer(player, message);
        }
    }

    @Override public Type<VehicleDoorSync> type() { return TYPE; }
}
