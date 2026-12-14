package jp.omiyalab.trainlighting.vehicle;

import moe.plushie.armourers_workshop.core.blockentity.SkinnableBlockEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import java.util.concurrent.ConcurrentHashMap;

/** One sparse index per loaded level. Coordinates are in the same storage frame as the parent. */
public final class DoorOverlap {
    public interface Index { ConcurrentHashMap<Long,SkinnableBlockEntity> omiya$doorOwners(); }
    private DoorOverlap() {}
    private static final java.util.Map<net.minecraft.server.level.ServerLevel,java.util.Map<BlockPos,SkinnableBlockEntity>> VACATED =
            new java.util.IdentityHashMap<>();
    public static void vacated(net.minecraft.server.level.ServerLevel level, BlockPos pos, SkinnableBlockEntity owner) {
        VACATED.computeIfAbsent(level,k->new java.util.HashMap<>()).put(pos.immutable(),owner);
    }
    public static void finish(net.neoforged.neoforge.event.tick.LevelTickEvent.Post event) {
        if (!(event.getLevel() instanceof net.minecraft.server.level.ServerLevel level)) return;
        var cells=VACATED.remove(level);
        if (cells==null) return;
        cells.forEach((pos,owner)->{
            if (!level.isLoaded(pos) || parent(level,pos)!=owner || !level.isEmptyBlock(pos)
                    || !(owner instanceof PlacedDoors.Holder holder)) return;
            var car=holder.omiya$doors();
            if (car==null || !car.sharedCell(pos) || !level.setBlock(pos,owner.getBlockState().setValue(
                    moe.plushie.armourers_workshop.core.block.SkinnableBlock.DOOR_BODY_ANCHOR,false),2)) return;
            if (level.getBlockEntity(pos) instanceof SkinnableBlockEntity child) {
                var data=new moe.plushie.armourers_workshop.core.utils.TagSerializer(moe.plushie.armourers_workshop.core.utils.SerializationContext.from(child));
                new moe.plushie.armourers_workshop.core.data.SkinBlockPlaceContext.Part(pos.subtract(owner.getBlockPos()),
                        moe.plushie.armourers_workshop.core.math.OpenRectangle3i.ZERO).serialize(data);
                child.readAdditionalData(data);
                child.updateBlockStates();
            }
        });
    }
    public static boolean register(SkinnableBlockEntity parent) {
        var level = parent.getLevel();
        if (level == null || !parent.isParent()) return false;
        var owners = ((Index)level).omiya$doorOwners();
        owners.entrySet().removeIf(entry -> entry.getValue() == parent);
        if (!(parent instanceof PlacedDoors.Holder holder)) return false;
        var car = holder.omiya$doors();
        if (car == null) return false;
        for (var pos : car.sharedCells()) owners.put(pos.asLong(), parent);
        return true;
    }
    public static void remove(SkinnableBlockEntity parent) {
        if (parent.getLevel() == null || !parent.isParent()) return;
        var owners = ((Index)parent.getLevel()).omiya$doorOwners();
        owners.entrySet().removeIf(entry -> entry.getValue() == parent);
    }
    public static SkinnableBlockEntity parent(Level level, BlockPos pos) {
        var map = ((Index)level).omiya$doorOwners();
        if (pos==null || map.isEmpty()) return null;
        var parent = map.get(pos.asLong());
        return parent != null && !parent.isRemoved() ? parent : null;
    }
}
