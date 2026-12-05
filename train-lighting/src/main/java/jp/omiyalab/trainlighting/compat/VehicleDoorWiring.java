package jp.omiyalab.trainlighting.compat;

import edn.lakeopossmc.drivebysable.client.ClientCableNetworkHandler;
import jp.omiyalab.trainlighting.vehicle.PlacedDoors;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import java.lang.ref.WeakReference;

/** The tool stores a fixed port even when the player clicks the top of a moving leaf. */
public final class VehicleDoorWiring {
    private VehicleDoorWiring() {}
    private static WeakReference<PlacedDoors> lastCar = new WeakReference<>(null);
    private static BlockPos lastPos;
    private static Vec3 lastEye, lastLook;
    private static long lastTick, lastRevision;
    private static PlacedDoors.CableHit lastHit;

    public static PlacedDoors.CableHit hovered(Player player) {
        if (!(Minecraft.getInstance().hitResult instanceof BlockHitResult hit) || hit.getType()!=HitResult.Type.BLOCK)
            return null;
        var pos = hit.getBlockPos();
        var car = PlacedDoors.at(player.level(),pos);
        if (car == null) return null;
        var eye = player.getEyePosition();
        var look = player.getLookAngle();
        long tick = player.level().getGameTime(), revision = car.state.poseRevision();
        if (car == lastCar.get() && tick == lastTick && revision == lastRevision && pos.equals(lastPos)
                && eye.equals(lastEye) && look.equals(lastLook)) return lastHit;
        if (car != lastCar.get()) lastCar = new WeakReference<>(car);
        lastPos = pos.immutable();
        lastEye = eye;
        lastLook = look;
        lastTick = tick;
        lastRevision = revision;
        return lastHit = car.cableHit(pos, player);
    }

    public static boolean use(Player player, BlockHitResult hit, boolean cutter) {
        if (cutter && player.isShiftKeyDown()) return false;
        var picked = hovered(player);
        if (picked == null) {
            var car = PlacedDoors.at(player.level(),hit.getBlockPos());
            if (car == null || !car.doorCell(hit.getBlockPos()) || !(player.level().getBlockState(hit.getBlockPos()).getBlock()
                    instanceof moe.plushie.armourers_workshop.core.block.SkinnableBlock)) return false;
            player.displayClientMessage(Component.literal("请对准门扇、按钮或门心接线框"),true);
            return true;
        }
        var endpoint = picked.port();
        var event = new PlayerInteractEvent.RightClickBlock(player, InteractionHand.MAIN_HAND, endpoint,
                hit.withPosition(endpoint));
        ClientCableNetworkHandler.onRightClickBlock(event);
        return true;
    }
}
