package jp.omiyalab.trainlighting.assembly;

import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import moe.plushie.armourers_workshop.core.blockentity.SkinnableBlockEntity;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.neoforge.event.tick.LevelTickEvent;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.WeakHashMap;

/** Reused Sable chunks can contain a live parent without a vanilla ticker. */
public final class AssemblyRecovery {
    public interface Parent {
        void omiya$finishAssembly(long tick);
    }

    private static final WeakHashMap<ServerLevel,List<WeakReference<SkinnableBlockEntity>>> parents = new WeakHashMap<>();

    private AssemblyRecovery() {}

    public static void finish(LevelTickEvent.Post event) {
        if (!(event.getLevel() instanceof ServerLevel level)) return;
        long tick = level.getGameTime();
        if (tick % 20 == 0) {
            var container = SubLevelContainer.getContainer(level);
            if (container == null) return;
            var active = parents.computeIfAbsent(level, unused -> new ArrayList<>());
            active.clear();
            for (var body : container.getAllSubLevels())
                for (var holder : body.getPlot().getLoadedChunks())
                    for (var entity : holder.getChunk().getBlockEntities().values())
                        if (entity instanceof SkinnableBlockEntity skin && skin.isParent())
                            active.add(new WeakReference<>(skin));
        }
        var active = parents.get(level);
        if (active == null) return;
        for (var ref : active) {
            var skin = ref.get();
            if (skin instanceof Parent parent && !skin.isRemoved() && skin.getLevel() == level
                    && level.hasChunkAt(skin.getBlockPos()) && level.getBlockEntity(skin.getBlockPos()) == skin)
                parent.omiya$finishAssembly(tick);
        }
    }
}
