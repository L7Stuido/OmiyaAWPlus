package jp.omiyalab.trainlighting.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import jp.omiyalab.trainlighting.vehicle.DoorOverlap;
import jp.omiyalab.trainlighting.vehicle.PlacedDoors;
import moe.plushie.armourers_workshop.core.block.SkinnableBlock;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.*;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(BlockBehaviour.BlockStateBase.class)
abstract class VehicleDoorSharedShape {
    @ModifyReturnValue(method={"isViewBlocking","isSuffocating"},at=@At("RETURN"))
    private boolean omiya$doorVolume(boolean original,BlockGetter getter,BlockPos pos) {
        if (!original || !(((BlockState)(Object)this).getBlock() instanceof SkinnableBlock)
                || pos == null || !(getter.getBlockEntity(pos) instanceof moe.plushie.armourers_workshop.core.blockentity.SkinnableBlockEntity block))
            return original;
        var parent = block.getParent();
        return !(parent instanceof PlacedDoors.Holder holder && holder.omiya$hasDoorCells());
    }
    @ModifyReturnValue(method="canBeReplaced(Lnet/minecraft/world/item/context/BlockPlaceContext;)Z",at=@At("RETURN"))
    private boolean omiya$shareDoor(boolean vanilla,BlockPlaceContext ctx) {
        if (vanilla || !(((BlockState)(Object)this).getBlock() instanceof SkinnableBlock)
                || !(ctx.getItemInHand().getItem() instanceof BlockItem item) || item.getBlock() instanceof SkinnableBlock) return vanilla;
        var pos=ctx.getClickedPos();
        var parent=DoorOverlap.parent(ctx.getLevel(),pos);
        var car = parent instanceof PlacedDoors.Holder holder ? holder.omiya$doors() : null;
        return car != null && car.sharedCell(pos);
    }

    @ModifyReturnValue(method="getCollisionShape(Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/phys/shapes/CollisionContext;)Lnet/minecraft/world/phys/shapes/VoxelShape;",at=@At("RETURN"))
    private VoxelShape omiya$playerCollision(VoxelShape original,BlockGetter getter,BlockPos pos,CollisionContext context) {
        Player player=context instanceof EntityCollisionContext entity && entity.getEntity() instanceof Player p
                ? p : PlacedDoors.SABLE_COLLISION_PLAYER.get();
        return player==null ? original : omiya$combine(original,player.level(),pos,false);
    }

    @ModifyReturnValue(method="getCollisionShape(Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/phys/shapes/VoxelShape;",at=@At("RETURN"))
    private VoxelShape omiya$cachedCollision(VoxelShape original,BlockGetter getter,BlockPos pos) {
        var player=PlacedDoors.SABLE_COLLISION_PLAYER.get();
        return player==null ? original : omiya$combine(original,player.level(),pos,false);
    }

    @ModifyReturnValue(method="getShape(Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/phys/shapes/CollisionContext;)Lnet/minecraft/world/phys/shapes/VoxelShape;",at=@At("RETURN"))
    private VoxelShape omiya$outline(VoxelShape original,BlockGetter getter,BlockPos pos,CollisionContext context) {
        if (Boolean.TRUE.equals(PlacedDoors.PICK_EQUIPMENT.get())) return original;
        return getter instanceof Level level ? omiya$combine(original,level,pos,true) : original;
    }

    @Unique private VoxelShape omiya$combine(VoxelShape original, Level level, BlockPos pos, boolean outline) {
        var state=(BlockState)(Object)this;
        if (original==Shapes.block() || state.getBlock() instanceof SkinnableBlock || state.isAir()) return original;
        var parent=DoorOverlap.parent(level,pos);
        if (!(parent instanceof PlacedDoors.Holder holder) || parent==PlacedDoors.IGNORED_OUTLINE.get()) return original;
        var car=holder.omiya$doors();
        if (car==null || !(outline ? car.doorCell(pos) : car.sharedCell(pos))) return original;
        return car.sharedShape(pos,outline,original);
    }
}
