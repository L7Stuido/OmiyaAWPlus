package jp.omiyalab.trainlighting.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.ryanhcode.sable.companion.math.BoundingBox3i;
import dev.ryanhcode.sable.companion.math.BoundingBox3ic;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import jp.omiyalab.trainlighting.vehicle.PlacedDoors;
import jp.omiyalab.trainlighting.vehicle.DoorAssemblyMove;
import moe.plushie.armourers_workshop.core.blockentity.SkinnableBlockEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import java.util.HashSet;
import java.util.LinkedHashSet;

@Pseudo
@Mixin(targets="dev.ryanhcode.sable.api.SubLevelAssemblyHelper",remap=false)
abstract class VehicleDoorAssembly {
    @WrapMethod(method="assembleBlocks")
    private static ServerSubLevel omiya$assemble(ServerLevel level, BlockPos anchor, Iterable<BlockPos> blocks,
            BoundingBox3ic bounds, Operation<ServerSubLevel> original) {
        var selection = new LinkedHashSet<BlockPos>();
        var parents = new HashSet<BlockPos>();
        var doorCells = new LinkedHashSet<BlockPos>();
        for (var pos : blocks) {
            selection.add(pos.immutable());
            var part = level.getBlockEntity(pos) instanceof SkinnableBlockEntity skin ? skin : null;
            var parent = part != null ? part.getParent() : jp.omiyalab.trainlighting.vehicle.DoorOverlap.parent(level,pos);
            if (!(parent instanceof PlacedDoors.Holder holder) || !parent.isParent() || !holder.omiya$hasDoorCells()) continue;
            var origin = parent.getBlockPos();
            if (part!=parent && !parent.getRefers().contains(pos.subtract(origin))) continue;
            if (!parents.add(origin)) continue;
            doorCells.add(origin);
            for (var offset : parent.getRefers()) {
                var childPos = origin.offset(offset);
                if (level.getBlockEntity(childPos) instanceof SkinnableBlockEntity child ? child.getParentPos().equals(origin)
                        : !level.getBlockState(childPos).isAir() && jp.omiyalab.trainlighting.vehicle.DoorOverlap.parent(level,childPos)==parent)
                    doorCells.add(childPos);
            }
        }
        if (doorCells.isEmpty()) return original.call(level,anchor,selection,bounds);
        selection.addAll(doorCells);
        // Sable deletes a newly assembled plot with zero mass. Only a standalone decoration
        // needs a physical anchor; a real chassis already supplies its mass and inertia.
        boolean hasMass = selection.stream().anyMatch(p ->
                dev.ryanhcode.sable.physics.config.block_properties.PhysicsBlockPropertyHelper.getMass(level,p,level.getBlockState(p)) > 0);
        if (!hasMass) {
            var origin=parents.stream().min(BlockPos::compareTo).orElseThrow();
            level.setBlock(origin, level.getBlockState(origin).setValue(
                    moe.plushie.armourers_workshop.core.block.SkinnableBlock.DOOR_BODY_ANCHOR,true),2);
        }
        var expanded = new BoundingBox3i(bounds);
        for (var pos : doorCells) expanded.expandTo(pos.getX(),pos.getY(),pos.getZ());
        var previous = DoorAssemblyMove.ACTIVE.get();
        DoorAssemblyMove.ACTIVE.set(new DoorAssemblyMove(level,doorCells));
        try {
            return original.call(level,anchor,selection,expanded);
        } finally {
            if (previous == null) DoorAssemblyMove.ACTIVE.remove();
            else DoorAssemblyMove.ACTIVE.set(previous);
        }
    }
}
