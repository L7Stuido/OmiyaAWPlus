package jp.omiyalab.trainlighting.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import jp.omiyalab.trainlighting.vehicle.PlacedDoors;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(Player.class)
abstract class VehicleDoorPlayerPose {
    // Sable checks sublevels for headroom after vanilla's check, without passing the player.
    @WrapMethod(method = "canPlayerFitWithinBlocksAndEntitiesWhen")
    private boolean omiya$usePlayerShapesForPose(Pose pose, Operation<Boolean> original) {
        var context = PlacedDoors.SABLE_COLLISION_PLAYER;
        var player = (Player) (Object) this;
        var previous = context.get();
        if (previous == player) return original.call(pose);
        context.set(player);
        try {
            return original.call(pose);
        } finally {
            if (previous == null) context.remove();
            else context.set(previous);
        }
    }
}
