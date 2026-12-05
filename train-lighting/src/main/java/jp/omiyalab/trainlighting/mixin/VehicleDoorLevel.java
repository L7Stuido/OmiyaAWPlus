package jp.omiyalab.trainlighting.mixin;

import jp.omiyalab.trainlighting.vehicle.DoorOverlap;
import moe.plushie.armourers_workshop.core.blockentity.SkinnableBlockEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import java.util.concurrent.ConcurrentHashMap;

@Mixin(Level.class)
abstract class VehicleDoorLevel implements DoorOverlap.Index {
    @org.spongepowered.asm.mixin.injection.Inject(method="setBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;II)Z",
            at=@org.spongepowered.asm.mixin.injection.At("HEAD"))
    private void omiya$vacated(BlockPos pos,net.minecraft.world.level.block.state.BlockState next,int flags,int depth,
            org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable<Boolean> result) {
        if (!next.isAir() || omiya$owners.isEmpty() || !((Object)this instanceof net.minecraft.server.level.ServerLevel level)) return;
        var owner=DoorOverlap.parent(level,pos);
        if(owner==null || level.getBlockState(pos).getBlock() instanceof moe.plushie.armourers_workshop.core.block.SkinnableBlock) return;
        DoorOverlap.vacated(level,pos,owner);
    }
    @Unique private final ConcurrentHashMap<Long,SkinnableBlockEntity> omiya$owners = new ConcurrentHashMap<>();
    public ConcurrentHashMap<Long,SkinnableBlockEntity> omiya$doorOwners() { return omiya$owners; }
}
