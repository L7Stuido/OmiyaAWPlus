package jp.omiyalab.omiyadoors.client.render;

import dev.ryanhcode.sable.companion.ClientSubLevelAccess;
import dev.ryanhcode.sable.companion.math.BoundingBox3d;
import dev.ryanhcode.sable.companion.math.BoundingBox3ic;
import java.util.IdentityHashMap;
import net.minecraft.client.renderer.culling.Frustum;

/** Render-thread cache shared by doors on the same body in the current camera pass. */
final class SableDoorVisibility {
    private final IdentityHashMap<ClientSubLevelAccess, Boolean> bodies = new IdentityHashMap<>();
    private Frustum frustum;

    static boolean hasBounds(BoundingBox3ic bounds) {
        return bounds != null && bounds.minX() <= bounds.maxX()
            && bounds.minY() <= bounds.maxY() && bounds.minZ() <= bounds.maxZ();
    }

    boolean isVisible(Frustum pass, ClientSubLevelAccess body, BoundingBox3ic storageBounds) {
        if (pass == null || !hasBounds(storageBounds)) return true;
        if (pass != frustum) {
            bodies.clear();
            frustum = pass;
        }
        Boolean known = bodies.get(body);
        if (known != null) return known;

        // The integer plot includes its last block. The constructor includes that block's outer face.
        // Use the same interpolated pose as the geometry, even when the body rotates between ticks.
        BoundingBox3d world = new BoundingBox3d(storageBounds).transform(body.renderPose());
        boolean visible = pass.isVisible(world.toMojang());
        bodies.put(body, visible);
        return visible;
    }

    void clear() {
        bodies.clear();
        frustum = null;
    }
}
