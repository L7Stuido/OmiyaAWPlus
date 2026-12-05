package jp.omiyalab.trainlighting;

import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.sublevel.ClientSubLevel;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3d;

final class MovingLights {
    static void selectWorldLights(ClientLevel level, WorldBlockLights lights) {
        var container=SubLevelContainer.getContainer(level);
        if (container==null) return;
        for (var body:container.getAllSubLevels()) {
            if (!(body instanceof ClientSubLevel sub) || sub.isRemoved()) continue;
            var b=sub.boundingBox();
            lights.includeWorld(b.minX(),b.minY(),b.minZ(),b.maxX(),b.maxY(),b.maxZ());
        }
    }
    static void collect(ClientLevel level) {
        var container = SubLevelContainer.getContainer(level);
        if (container == null) return;
        for (var body : container.getAllSubLevels()) {
            if (!(body instanceof ClientSubLevel sub)) continue;
            var transform = new LocalLights.Transform() {
                public java.util.UUID bodyId() { return sub.getUniqueId(); }
                public Vec3 point(Vec3 p,float partial) {
                    var v = new Vector3d(p.x,p.y,p.z);
                    sub.renderPose(partial).transformPosition(v);
                    return new Vec3(v.x,v.y,v.z);
                }
            };
            var plot = sub.getPlot();
            for (var holder : plot.getLoadedChunks())
                LocalLights.collectChunk(holder.getChunk(), transform);
        }
    }
}
