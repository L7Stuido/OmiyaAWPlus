package jp.omiyalab.trainlighting;

import java.util.LinkedHashSet;
import java.util.Set;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;

/** Cache candidate positions only. Emission, material and tint are read from the live world. */
public final class BlockOpticsIndex {
    private static final Map<LevelChunk, Set<BlockPos>> positions = new WeakHashMap<>();

    static synchronized Set<BlockPos> candidates(LevelChunk chunk) {
        return positions.computeIfAbsent(chunk, BlockOpticsIndex::scan);
    }

    private static Set<BlockPos> scan(LevelChunk chunk) {
        var found = new LinkedHashSet<BlockPos>();
        // findBlocks checks each section's palette before visiting its 4096 positions.
        chunk.findBlocks(BlockOptics::candidate, (pos, state) -> found.add(pos.immutable()));
        return found;
    }

    public static synchronized void blockChanged(LevelChunk chunk, BlockPos pos, BlockState previous, BlockState next) {
        var found=positions.get(chunk);
        if (found==null || previous==null || previous==next) return;
        boolean before=BlockOptics.candidate(previous), after=BlockOptics.candidate(next);
        if (before==after) return;
        if (after) found.add(pos.immutable());
        else found.remove(pos);
    }

    public static synchronized void invalidate(LevelChunk chunk) {
        positions.remove(chunk);
    }

    static synchronized void clear() {
        positions.clear();
    }
}
