package jp.omiyalab.trainlighting.mixin;

import jp.omiyalab.trainlighting.vehicle.PlacedDoors;
import moe.plushie.armourers_workshop.core.block.SkinnableBlock;
import moe.plushie.armourers_workshop.core.blockentity.SkinnableBlockEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.*;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value=SkinnableBlock.class,remap=false)
abstract class VehicleDoorBlock {
    @com.llamalad7.mixinextras.injector.v2.WrapWithCondition(method="abi$onRemove",at=@At(value="INVOKE",target="Lmoe/plushie/armourers_workshop/core/block/SkinnableBlock;brokenByAnything(Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/world/entity/player/Player;)V"))
    private boolean omiya$keepCarOnReplace(SkinnableBlock block,Level level,BlockPos pos,BlockState old,Player player,
            BlockState previous, Level world, BlockPos source, BlockState next, boolean moving) {
        if (next.isAir()) return true;
        var parent = jp.omiyalab.trainlighting.vehicle.DoorOverlap.parent(level,pos);
        if (parent==null || parent.getBlockPos().equals(pos)) return true;
        var car=parent instanceof PlacedDoors.Holder h ? h.omiya$doors() : null;
        return car==null || !car.sharedCell(pos);
    }

    @Inject(method="brokenByAnything",at=@At("HEAD"),cancellable=true)
    private void omiya$keepMovingParts(Level level, BlockPos pos, BlockState state, Player player,
            org.spongepowered.asm.mixin.injection.callback.CallbackInfo ci) {
        var move = jp.omiyalab.trainlighting.vehicle.DoorAssemblyMove.ACTIVE.get();
        if (move != null && move.level() == level && move.cells().contains(pos)) ci.cancel();
    }

    @Inject(method="abi$getShape",at=@At("HEAD"),cancellable=true)
    private void omiya$outline(BlockState state,BlockGetter getter,BlockPos pos,CollisionContext context,CallbackInfoReturnable<VoxelShape> out) {
        if (Boolean.TRUE.equals(PlacedDoors.PICK_EQUIPMENT.get())) {
            out.setReturnValue(Shapes.empty());
            return;
        }
        var ignored = PlacedDoors.IGNORED_OUTLINE.get();
        if (ignored!=null && getter.getBlockEntity(pos) instanceof moe.plushie.armourers_workshop.core.blockentity.SkinnableBlockEntity aw
                && aw.getParent()==ignored) {
            out.setReturnValue(Shapes.empty());
            return;
        }
        if (getter.getBlockEntity(pos) instanceof SkinnableBlockEntity parent && parent.isParent()) {
            out.setReturnValue(Shapes.block());
            return;
        }
        var vehicle=PlacedDoors.at(getter,pos);
        if(vehicle!=null && vehicle.owner==PlacedDoors.IGNORED_OUTLINE.get()) { out.setReturnValue(Shapes.empty()); return; }
        if(vehicle!=null) {
            if (!vehicle.doorCell(pos)) {
                out.setReturnValue(Shapes.empty());
                return;
            }
            var shape=vehicle.shape(pos,true);
            if(shape!=null) out.setReturnValue(shape);
            return;
        }
        if (omiya$vehiclePart(getter,pos)) {
            // A vehicle body cell is rendered by AW, but its full placeholder
            // cube must not hide a block behind the model from the crosshair.
            out.setReturnValue(Shapes.empty());
        }
    }

    @Inject(method="abi$getCollisionShape",at=@At("HEAD"),cancellable=true)
    private void omiya$collision(BlockState state,BlockGetter getter,BlockPos pos,CollisionContext context,CallbackInfoReturnable<VoxelShape> out) {
        boolean player=context instanceof EntityCollisionContext entity && entity.getEntity() instanceof Player;
        if(!player && PlacedDoors.SABLE_COLLISION_PLAYER.get()==null) {
            boolean nonplayer = context instanceof EntityCollisionContext query && query.getEntity()!=null
                    || Boolean.TRUE.equals(PlacedDoors.SABLE_NONPLAYER_COLLISION.get());
            if (nonplayer) {
                var car = PlacedDoors.at(getter,pos);
                if (car != null && car.model.hasMarkedSolids()) {
                    out.setReturnValue(Shapes.empty());
                    return;
                }
            }
            if (state.getValue(SkinnableBlock.DOOR_BODY_ANCHOR)) out.setReturnValue(Shapes.block());
            return;
        }
        var vehicle=PlacedDoors.at(getter,pos);
        if(vehicle!=null) {var shape=vehicle.shape(pos,false); if(shape!=null) out.setReturnValue(shape);}
        else if (omiya$vehiclePart(getter,pos)) out.setReturnValue(Shapes.empty());
    }

    private static boolean omiya$vehiclePart(BlockGetter getter, BlockPos pos) {
        if (!(getter.getBlockEntity(pos) instanceof SkinnableBlockEntity block)) return false;
        var parent = block.getParent();
        return parent instanceof PlacedDoors.Holder holder && holder.omiya$hasDoorCells();
    }
}
