package jp.omiyalab.trainlighting.vehicle;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import moe.plushie.armourers_workshop.core.entity.SeatEntity;
import moe.plushie.armourers_workshop.core.utils.OpenEntitySpawnReason;
import moe.plushie.armourers_workshop.init.ModEntityTypes;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import java.util.HashSet;
import java.util.List;

/** Server thread API. Positions use the model block's frame (Sable storage for assembled vehicles). */
public final class VehicleSeats {
    private static final String SEAT = "OmiyaSeatIndex";

    private VehicleSeats() {}

    public static int driverSeat(ServerLevel level, BlockPos anchor) {
        if (anchor == null || !level.hasChunkAt(anchor)) return 0;
        return level.getBlockEntity(anchor) instanceof PlacedDoors.Holder owner ? owner.omiya$driverSeat() : 0;
    }

    public static BlockPos occupiedCab(ServerPlayer player) {
        if (!(player.getVehicle() instanceof SeatEntity seat)) return null;
        int index = seat.getPersistentData().getInt(SEAT);
        var anchor = seat.getBlockPos();
        if (index <= 0 || anchor == null || !player.serverLevel().hasChunkAt(anchor)) return null;
        if (!(player.serverLevel().getBlockEntity(anchor) instanceof PlacedDoors.Holder owner)) return null;
        return index == owner.omiya$driverSeat() || index == owner.omiya$rearDriverSeat() ? anchor : null;
    }

    /** Ordered cushion centers. The first seat has command/API number 1. */
    public static List<Vec3> positions(ServerLevel level, BlockPos anchor) {
        var vehicle = level.isLoaded(anchor) ? PlacedDoors.at(level,anchor) : null;
        if (vehicle == null) return List.of();
        var center = vehicle.owner.getBlockPos().getCenter();
        return vehicle.seats().stream().map(seat -> center.add(seat.top())).toList();
    }

    public static boolean sit(ServerLevel level, BlockPos anchor, int number, LivingEntity rider) {
        if (!level.getServer().isSameThread() || !level.isLoaded(anchor)) return false;
        var vehicle = PlacedDoors.at(level,anchor);
        return vehicle != null && sit(vehicle,number,rider);
    }

    static boolean sit(PlacedDoors vehicle, int number, LivingEntity rider) {
        if (!(vehicle.owner.getLevel() instanceof ServerLevel level) || vehicle.owner.isRemoved()
                || rider.level()!=level || !rider.isAlive() || rider.isSpectator() || rider.isPassenger()
                || rider instanceof SeatEntity) return false;
        var seats = vehicle.seats();
        if (number < 1 || number > seats.size()) return false;
        var anchor = vehicle.owner.getBlockPos();
        var point = anchor.getCenter().add(seats.get(number-1).top());
        if (!level.isLoaded(BlockPos.containing(point))) return false;
        // AW seats have zero size. Query a small neighborhood, then match the exact cushion.
        var bounds = AABB.ofSize(point,.1,.1,.1);
        for (var seat : level.getEntitiesOfClass(SeatEntity.class,bounds)) {
            if (!seat.isAlive() || !anchor.equals(seat.getBlockPos()) || seat.distanceToSqr(point)>1e-8) continue;
            if (seat.isVehicle()) return false;
            seat.getPersistentData().putInt(SEAT,number);
            return rider.startRiding(seat);
        }
        var seat = ModEntityTypes.SEAT.get().create(level,anchor,null,OpenEntitySpawnReason.SPAWN_ITEM_USE);
        if (seat == null) return false;
        seat.setBlockPos(anchor);
        seat.setPos(point.x,point.y,point.z);
        seat.getPersistentData().putInt(SEAT,number);
        if (!level.addFreshEntity(seat)) return false;
        if (rider.startRiding(seat)) return true;
        seat.discard();
        return false;
    }

    public static boolean stand(LivingEntity rider) {
        if (!(rider.level() instanceof ServerLevel level) || !level.getServer().isSameThread()
                || !(rider.getVehicle() instanceof SeatEntity seat) || !seat.getPersistentData().contains(SEAT)) return false;
        rider.stopRiding();
        return !rider.isPassenger();
    }

    public static void register(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("awseat").requires(source -> source.hasPermission(2))
                .then(Commands.literal("sit").then(Commands.argument("target",EntityArgument.entity())
                        .executes(ctx -> aimed(ctx.getSource(),EntityArgument.getEntity(ctx,"target")))
                        .then(Commands.argument("anchor",BlockPosArgument.blockPos())
                                .then(Commands.argument("number",IntegerArgumentType.integer(1)).executes(ctx -> {
                                    Entity target = EntityArgument.getEntity(ctx,"target");
                                    var anchor = BlockPosArgument.getLoadedBlockPos(ctx,"anchor");
                                    int number = IntegerArgumentType.getInteger(ctx,"number");
                                    return result(ctx.getSource(),target instanceof LivingEntity living &&
                                            sit(ctx.getSource().getLevel(),anchor,number,living),true);
                                })))))
                .then(Commands.literal("stand").then(Commands.argument("target",EntityArgument.entity())
                        .executes(ctx -> result(ctx.getSource(),
                                EntityArgument.getEntity(ctx,"target") instanceof LivingEntity living && stand(living),false)))));
    }

    private static int aimed(CommandSourceStack source, Entity target) {
        if (!(source.getEntity() instanceof ServerPlayer player) || !(target instanceof LivingEntity rider))
            return result(source,false,true);
        // Only an explicit operator command enumerates the loaded anchors, once per model.
        var level = player.serverLevel();
        var owners = ((DoorOverlap.Index)level).omiya$doorOwners();
        PlacedDoors nearest = null;
        VehicleDoorModel.Hit best = null;
        for (var owner : new HashSet<>(owners.values())) {
            if (owner.isRemoved() || !(owner instanceof PlacedDoors.Holder holder)) continue;
            var vehicle = holder.omiya$doors();
            if (vehicle == null) continue;
            var hit = vehicle.pick(player,level.getGameTime());
            if (hit != null && (best == null || hit.t()<best.t())) {
                best = hit;
                nearest = vehicle;
            }
        }
        return result(source,best != null && best.isSeat() && sit(nearest,best.seatIndex(),rider),true);
    }

    private static int result(CommandSourceStack source, boolean ok, boolean sitting) {
        if (ok) source.sendSuccess(() -> Component.literal(sitting ? "已入座" : "已离座"),false);
        else source.sendFailure(Component.literal(sitting ? "请检查目标、座位位置和占用状态" : "目标未坐在模型座位上"));
        return ok ? 1 : 0;
    }
}
