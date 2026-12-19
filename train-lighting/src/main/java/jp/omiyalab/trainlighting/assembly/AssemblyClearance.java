package jp.omiyalab.trainlighting.assembly;

import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.api.physics.callback.BlockSubLevelCollisionCallback;
import dev.ryanhcode.sable.sublevel.system.SubLevelPhysicsSystem;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.Level;
import moe.plushie.armourers_workshop.core.blockentity.SkinnableBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.joml.Vector3d;

import java.util.*;

/** Index relative mounts on the AW parent. Only Rapier contacts against terrain use this index. */
public final class AssemblyClearance {
    public static final String KEY="OmiyaAssemblyMounts";
    private static final Map<Level,Map<BlockPos,BlockPos>> INDEX=new WeakHashMap<>();
    private static final BlockSubLevelCollisionCallback.CollisionResult PASS =
            new BlockSubLevelCollisionCallback.CollisionResult(new Vector3d(),true);

    private AssemblyClearance() {}

    public static boolean eligible(BlockState state) {
        return switch (BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString()) {
            case "create:railway_casing","create:copycat_panel","dashpanels:wall_control_panel" -> true;
            default -> false;
        };
    }

    public static synchronized void update(BlockEntity parent,CompoundTag tag,boolean add) {
        var level=parent.getLevel();
        if (tag==null || level==null) return;
        if (add && level.isClientSide && tag.contains("VehiclePack"))
            jp.omiyalab.trainlighting.vehiclepack.VehiclePackClient.track(tag.getCompound("VehiclePack").getString("sha256"));
        var offsets=tag.getLongArray("Cells");
        if (offsets.length>4608) return;
        var cells=INDEX.computeIfAbsent(level,ignored->new HashMap<>());
        var root=parent.getBlockPos();
        for (long packed:offsets) {
            var offset=BlockPos.of(packed);
            if (offset.distManhattan(BlockPos.ZERO)>384) continue;
            var pos=root.offset(offset);
            if (add) cells.put(pos,root);
            else cells.remove(pos,root);
        }
    }

    private static synchronized BlockPos owner(Level level,BlockPos cell) {
        var map=INDEX.get(level);
        return map==null?null:map.get(cell);
    }

    public static BlockPos parentAt(Level level, BlockPos cell) {
        if (level==null || cell==null || !level.hasChunkAt(cell)) return null;
        BlockPos root;
        if (level.getBlockEntity(cell) instanceof SkinnableBlockEntity skin) {
            root=skin.isParent() ? cell : skin.getParentPos();
        } else {
            if (!eligible(level.getBlockState(cell))) return null;
            root=owner(level,cell);
        }
        if (root==null || !level.hasChunkAt(root)
                || !(level.getBlockEntity(root) instanceof SkinnableBlockEntity parent)
                || !parent.isParent() || parent.isRemoved()) return null;
        return Sable.HELPER.getContaining(level,cell)==Sable.HELPER.getContaining(level,root) ? root.immutable() : null;
    }

    public static BlockSubLevelCollisionCallback wrap(BlockSubLevelCollisionCallback original) {
        return (pos,other,velocity,impulse)->{
            var system=SubLevelPhysicsSystem.getCurrentlySteppingSystem();
            if (system!=null && other!=null) {
                var level=system.getLevel();
                var root=owner(level,pos);
                if (root!=null && Sable.HELPER.getContaining(level,other)==null) {
                    var body=Sable.HELPER.getContaining(level,pos);
                    if (body!=null && body==Sable.HELPER.getContaining(level,root)) return PASS;
                }
            }
            return original==null?BlockSubLevelCollisionCallback.CollisionResult.NONE:
                    original.sable$onCollision(pos,other,velocity,impulse);
        };
    }
}
