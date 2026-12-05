package jp.omiyalab.trainlighting;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector4f;

/** One pose per rigid light mount. Local origins keep Sable's remote storage plots precise. */
final class LampBodyFrames {
    record Mount(Vec3 origin,int index) {
        Vector4f point(Vec3 local,float radius) {
            return new Vector4f((float)(local.x-origin.x),(float)(local.y-origin.y),(float)(local.z-origin.z),radius);
        }
    }
    private final IdentityHashMap<LocalLights.Transform,Mount> mounts=new IdentityHashMap<>();
    final List<Matrix4f> poses=new ArrayList<>();

    void clear() { mounts.clear(); poses.clear(); }

    Mount get(LocalLights.Transform transform,Vec3 local,float partial,Vec3 tableOrigin) {
        if (transform==LocalLights.WORLD) return null;
        if (mounts.containsKey(transform)) return mounts.get(transform);
        var origin=new Vec3(Math.floor(local.x/16)*16,Math.floor(local.y/16)*16,Math.floor(local.z/16)*16);
        var center=transform.point(origin,partial);
        var x=transform.point(origin.add(1,0,0),partial).subtract(center);
        var y=transform.point(origin.add(0,1,0),partial).subtract(center);
        var z=transform.point(origin.add(0,0,1),partial).subtract(center);
        // Non-rigid contraptions keep the original per-light world-space path.
        Mount mount=null;
        if (Math.abs(x.lengthSqr()-1)<1e-5 && Math.abs(y.lengthSqr()-1)<1e-5 && Math.abs(z.lengthSqr()-1)<1e-5
                && Math.abs(x.dot(y))<1e-5 && Math.abs(x.dot(z))<1e-5 && Math.abs(y.dot(z))<1e-5) {
            mount=new Mount(origin,poses.size());
            poses.add(new Matrix4f((float)x.x,(float)x.y,(float)x.z,0,(float)y.x,(float)y.y,(float)y.z,0,
                    (float)z.x,(float)z.y,(float)z.z,0,(float)(center.x-tableOrigin.x),(float)(center.y-tableOrigin.y),(float)(center.z-tableOrigin.z),1));
        }
        mounts.put(transform,mount);
        return mount;
    }
}
