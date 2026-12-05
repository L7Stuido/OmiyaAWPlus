package jp.omiyalab.trainlighting.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import org.spongepowered.asm.mixin.Pseudo;
import jp.omiyalab.trainlighting.vehicle.PlacedDoors;
import moe.plushie.armourers_workshop.core.block.SkinnableBlock;
import moe.plushie.armourers_workshop.core.blockentity.SkinnableBlockEntity;
import net.minecraft.core.BlockPos;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import java.util.ArrayList;
import java.util.List;

/** AW sweeps may consist of separate islands. They belong to the parent during Sable's connectivity walk. */
@Pseudo
@Mixin(targets="dev.ryanhcode.sable.sublevel.plot.heat.SubLevelHeatMapManager",remap=false)
abstract class VehicleDoorConnectivity {
    @Shadow @Final private ServerSubLevel subLevel;
    private static final String NEIGHBORS = "Ldev/ryanhcode/sable/sublevel/plot/heat/SubLevelHeatMapManager;DIRECTION_OFFSETS:[Lnet/minecraft/core/BlockPos;";

    @ModifyExpressionValue(method="step",at=@At(value="FIELD",target=NEIGHBORS,ordinal=0))
    private BlockPos[] omiya$fill(BlockPos[] offsets,@Local(index=1) BlockPos pos) { return omiya$linked(offsets,pos); }

    @ModifyExpressionValue(method="step",at=@At(value="FIELD",target=NEIGHBORS,ordinal=1))
    private BlockPos[] omiya$remove(BlockPos[] offsets,@Local(index=1) BlockPos pos) { return omiya$linked(offsets,pos); }

    @ModifyExpressionValue(method="step",at=@At(value="FIELD",target=NEIGHBORS,ordinal=2))
    private BlockPos[] omiya$check(BlockPos[] offsets,@Local(index=3) BlockPos pos) { return omiya$linked(offsets,pos); }

    @ModifyExpressionValue(method="step",at=@At(value="FIELD",target=NEIGHBORS,ordinal=3))
    private BlockPos[] omiya$checkNeighbor(BlockPos[] offsets,@Local(index=9) BlockPos pos) { return omiya$linked(offsets,pos); }

    @ModifyExpressionValue(method="onSolidAdded",at=@At(value="FIELD",target=NEIGHBORS))
    private BlockPos[] omiya$add(BlockPos[] offsets,BlockPos pos) { return omiya$linked(offsets,pos); }

    @Unique private BlockPos[] omiya$linked(BlockPos[] offsets,BlockPos pos) {
        var level=subLevel.getLevel();
        if (!(level.getBlockState(pos).getBlock() instanceof SkinnableBlock)) {
            if (level.getBlockState(pos).isAir()) return offsets;
            var parent=jp.omiyalab.trainlighting.vehicle.DoorOverlap.parent(level,pos);
            return parent==null ? offsets : org.apache.commons.lang3.ArrayUtils.add(offsets,parent.getBlockPos().subtract(pos));
        }
        if (!(level.getBlockEntity(pos) instanceof SkinnableBlockEntity part)) return offsets;
        var parent=part.getParent();
        if (!(parent instanceof PlacedDoors.Holder holder) || !holder.omiya$hasDoorCells()) return offsets;
        if (!part.isParent()) {
            var offset=parent.getBlockPos().subtract(pos);
            return parent.isParent() && parent.getRefers().contains(pos.subtract(parent.getBlockPos()))
                    ? org.apache.commons.lang3.ArrayUtils.add(offsets,offset) : offsets;
        }
        var linked=new ArrayList<>(List.of(offsets));
        for (var offset:parent.getRefers()) {
            if (BlockPos.ZERO.equals(offset)) continue;
            var other=pos.offset(offset);
            if (level.getBlockEntity(other) instanceof SkinnableBlockEntity child ? child.getParentPos().equals(pos)
                    : !level.getBlockState(other).isAir() && jp.omiyalab.trainlighting.vehicle.DoorOverlap.parent(level,other)==parent)
                linked.add(offset);
        }
        return linked.toArray(BlockPos[]::new);
    }
}
