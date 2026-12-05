package jp.omiyalab.trainlighting.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.ryanhcode.sable.api.math.LevelReusedVectors;
import dev.ryanhcode.sable.sublevel.entity_collision.SubLevelEntityCollision;
import jp.omiyalab.trainlighting.vehicle.PlacedDoors;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;

/** Sable normally queries block shapes without an entity context, including its step-up clearance pass. */
@Pseudo
@Mixin(targets="dev.ryanhcode.sable.sublevel.entity_collision.SubLevelEntityCollision",remap=false)
abstract class VehicleDoorSableCollision {
    @WrapMethod(method="collide")
    private static SubLevelEntityCollision.CollisionInfo omiya$playerCollision(Entity entity, Vec3 from, Vec3 movement,
            LevelReusedVectors vectors, Operation<SubLevelEntityCollision.CollisionInfo> original) {
        var previous=PlacedDoors.SABLE_COLLISION_PLAYER.get();
        var previousNonplayer=PlacedDoors.SABLE_NONPLAYER_COLLISION.get();
        var current=entity instanceof Player player ? player : null;
        boolean nonplayer=entity!=null && current==null;
        if (previous==current && nonplayer==Boolean.TRUE.equals(previousNonplayer))
            return original.call(entity,from,movement,vectors);
        if (current==null) PlacedDoors.SABLE_COLLISION_PLAYER.remove();
        else PlacedDoors.SABLE_COLLISION_PLAYER.set(current);
        if (nonplayer) PlacedDoors.SABLE_NONPLAYER_COLLISION.set(true);
        else PlacedDoors.SABLE_NONPLAYER_COLLISION.remove();
        try {
            return original.call(entity,from,movement,vectors);
        } finally {
            if (previous==null) PlacedDoors.SABLE_COLLISION_PLAYER.remove();
            else PlacedDoors.SABLE_COLLISION_PLAYER.set(previous);
            if (previousNonplayer==null) PlacedDoors.SABLE_NONPLAYER_COLLISION.remove();
            else PlacedDoors.SABLE_NONPLAYER_COLLISION.set(previousNonplayer);
        }
    }
}
