package jp.omiyalab.trainlighting;

import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import net.minecraft.core.Vec3i;
import net.minecraft.world.level.Level;
import java.util.UUID;

public final class SableDrawOwner {
    // Use the owning Sable storage plot, including its exact boundary; rendered hulls can overlap.
    public static UUID at(Level level,Vec3i storage) {
        if (level==null) return null;
        var container=SubLevelContainer.getContainer(level);
        if (container==null) return null;
        var plot=container.getPlot(storage.getX()>>4,storage.getZ()>>4);
        return plot==null ? null : plot.getSubLevel().getUniqueId();
    }
}
