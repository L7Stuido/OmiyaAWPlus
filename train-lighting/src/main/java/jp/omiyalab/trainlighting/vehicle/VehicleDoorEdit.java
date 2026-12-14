package jp.omiyalab.trainlighting.vehicle;

import java.io.*;
import java.util.*;
import jp.omiyalab.omiyadoors.block.DoorRange;
import moe.plushie.armourers_workshop.core.skin.door.IntegratedDoorSnapshot;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.*;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/** One ordered upload per player. Large OGG presets use bounded play-channel chunks. */
public record VehicleDoorEdit(BlockPos port,String skin,UUID transfer,int index,int count,byte[] bytes) implements CustomPacketPayload {
    private static final Type<VehicleDoorEdit> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath("omiya_train_lighting","vehicle_door_edit"));
    private static final int CHUNK=24*1024;
    private static final int MAX_BYTES=16*1024*1024;
    private record Incoming(BlockPos port,String skin,UUID transfer,int count,ByteArrayOutputStream data,long started) {}
    private static final Map<ServerPlayer,Incoming> INCOMING=new WeakHashMap<>();
    public Type<VehicleDoorEdit> type(){return TYPE;}

    public static void register(RegisterPayloadHandlersEvent event) {
        event.registrar("1").optional().playToServer(Manual.TYPE,
                StreamCodec.ofMember((Manual msg, RegistryFriendlyByteBuf buf) -> buf.writeBlockPos(msg.port),
                        buf -> new Manual(buf.readBlockPos())), Manual::handle);
        event.registrar("1").optional().playToServer(TYPE,StreamCodec.ofMember(VehicleDoorEdit::write,VehicleDoorEdit::read),VehicleDoorEdit::handle);
    }
    private void write(RegistryFriendlyByteBuf buf) {
        buf.writeBlockPos(port); buf.writeUtf(skin,1024); buf.writeUUID(transfer);
        buf.writeVarInt(index); buf.writeVarInt(count); buf.writeByteArray(bytes);
    }
    private static VehicleDoorEdit read(RegistryFriendlyByteBuf b) {
        return new VehicleDoorEdit(b.readBlockPos(),b.readUtf(1024),b.readUUID(),b.readVarInt(),b.readVarInt(),b.readByteArray(CHUNK));
    }
    public static void send(BlockPos port,String skin,CompoundTag config) {
        try {
            var output=new ByteArrayOutputStream();
            NbtIo.writeCompressed(config,output);
            var bytes=output.toByteArray();
            if(bytes.length>MAX_BYTES) throw new IllegalArgumentException("配置超过 16 MiB");
            int count=Math.ceilDiv(bytes.length,CHUNK);
            var id=UUID.randomUUID();
            for(int i=0;i<count;i++) PacketDistributor.sendToServer(new VehicleDoorEdit(port,skin,id,i,count,
                    Arrays.copyOfRange(bytes,i*CHUNK,Math.min((i+1)*CHUNK,bytes.length))));
        } catch(IOException error) {
            throw new IllegalStateException("无法压缩车门配置",error);
        }
    }
    public static boolean wrench(Player player) {
        return BuiltInRegistries.ITEM.getKey(player.getMainHandItem().getItem()).toString().equals("create:wrench");
    }
    static boolean useTarget(Player player, BlockPos pos) {
        var level = player.level();
        var vehicle = PlacedDoors.at(level,pos);
        if (vehicle == null || vehicle.model.doors.isEmpty() || !level.mayInteract(player,pos) || !withinReach(player,pos)) return false;
        boolean edit = wrench(player);
        if (!edit && !player.getMainHandItem().isEmpty()) return false;
        var hit = vehicle.pick(player,level.getGameTime());
        if (hit != null && hit.isSeat()) return false;
        if (edit && player.mayBuild()) VehicleDoorClient.edit(vehicle,pos,hit == null ? "" : hit.door());
        else if (!edit && hit != null) PacketDistributor.sendToServer(new Manual(pos.immutable()));
        else return false;
        return true;
    }
    // The interaction key can reach the player even when an SS43 item handler consumes vanilla block use.
    // Resolve the current server ray again so a stale or obstructed target cannot toggle a door.
    public record Manual(BlockPos port) implements CustomPacketPayload {
        static final Type<Manual> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("omiya_train_lighting","vehicle_door_use"));
        public Type<Manual> type() { return TYPE; }
        static void handle(Manual msg, IPayloadContext context) {
            context.enqueueWork(() -> {
                if (!(context.player() instanceof ServerPlayer player) || player.isSpectator()
                        || !player.getMainHandItem().isEmpty() || !player.level().isLoaded(msg.port)) return;
                var vehicle = PlacedDoors.at(player.level(),msg.port);
                if (vehicle == null) return;
                var hit = vehicle.pick(player,player.level().getGameTime());
                if (hit == null) return;
                var contact = player.getEyePosition().add(player.getLookAngle().scale((player.blockInteractionRange()+.01)*hit.t()));
                if (!player.level().mayInteract(player,BlockPos.containing(contact))) return;
                if (hit.isSeat()) {
                    if (!player.isSecondaryUseActive() && !VehicleSeats.sit(vehicle,hit.seatIndex(),player))
                        player.displayClientMessage(Component.literal("该座位当前无法入座"),true);
                } else vehicle.manual(hit.door(),player);
            });
        }
    }

    private static boolean withinReach(Player player,BlockPos pos) {
        double reach=player.blockInteractionRange()+.87;
        return player.getEyePosition().distanceToSqr(DoorRange.worldCenter(player.level(),pos.getCenter()))<=reach*reach;
    }

    private static void handle(VehicleDoorEdit msg,IPayloadContext context) {
        context.enqueueWork(()->{
            if(!(context.player() instanceof ServerPlayer player)) return;
            if(!player.mayBuild() || !wrench(player) || !withinReach(player,msg.port)
                    || !player.level().isLoaded(msg.port) || !player.level().mayInteract(player,msg.port)) return;
            var vehicle=PlacedDoors.at(player.level(),msg.port);
            if(vehicle==null || !vehicle.owner.getSkin().identifier().equals(msg.skin)) return;
            if(msg.count<1 || msg.count>Math.ceilDiv(MAX_BYTES,CHUNK) || msg.index<0 || msg.index>=msg.count
                    || msg.bytes.length==0 || (msg.index+1<msg.count && msg.bytes.length!=CHUNK)) return;
            long now=System.nanoTime();
            INCOMING.values().removeIf(v->now-v.started>60_000_000_000L);
            if(msg.index==0) INCOMING.put(player,new Incoming(msg.port,msg.skin,msg.transfer,msg.count,new ByteArrayOutputStream(),now));
            var part=INCOMING.get(player);
            if(part==null || !part.port.equals(msg.port) || !part.transfer.equals(msg.transfer)
                    || !part.skin.equals(msg.skin) || part.count!=msg.count || part.data.size()!=msg.index*CHUNK) return;
            if(part.data.size()+msg.bytes.length>MAX_BYTES){INCOMING.remove(player);return;}
            part.data.writeBytes(msg.bytes);
            if(msg.index+1!=msg.count) return;
            INCOMING.remove(player);
            try {
                var config=NbtIo.readCompressed(new ByteArrayInputStream(part.data.toByteArray()),NbtAccounter.create(32L*1024*1024));
                if(IntegratedDoorSnapshot.save(vehicle.owner,config)) {
                    player.displayClientMessage(Component.literal("已保存本车车门设置"),true);
                }
            } catch(IOException | RuntimeException error) {
                player.displayClientMessage(Component.literal("车门配置读取失败"),true);
            }
        });
    }
}
