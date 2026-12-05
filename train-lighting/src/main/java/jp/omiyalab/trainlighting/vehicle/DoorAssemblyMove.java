package jp.omiyalab.trainlighting.vehicle;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import java.util.Set;

/** Source cells being transferred atomically by Sable on this thread. */
public record DoorAssemblyMove(Level level, Set<BlockPos> cells) {
    public static final ThreadLocal<DoorAssemblyMove> ACTIVE = new ThreadLocal<>();
}
