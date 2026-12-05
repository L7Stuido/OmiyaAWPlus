package jp.omiyalab.trainlighting;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;

/** Additional independently mounted hulls share a voxel store; only poses change when a train moves. */
final class ExtraShells {
    private final DoorTable poses = new DoorTable();
    private final DoorTable voxels = new DoorTable();
    private final IdentityHashMap<ShellVolume,Integer> addresses = new IdentityHashMap<>();
    private int count;

    int poseTexture() { return poses.texture; }
    int voxelTexture() { return voxels.texture; }
    int count() { return count; }

    private record Part(Cabin cabin, Vector3f low, Vector3f high) {}

    void update(List<Cabin> cabins, List<LocalLights.Slot> lights) {
        update(cabins,lights,net.minecraft.world.phys.Vec3.ZERO);
    }

    void update(List<Cabin> cabins, List<LocalLights.Slot> lights, net.minecraft.world.phys.Vec3 offset) {
        if (cabins.size()<=LocalLights.CABINS || lights.isEmpty()) {
            count=0;
            return;
        }
        var selected=new ArrayList<Part>();
        var needed=new IdentityHashMap<ShellVolume,Boolean>();
        for (int i=LocalLights.CABINS;i<cabins.size();i++) {
            var cabin=cabins.get(i);
            if (cabin.volume==null) continue;
            var low=new Vector3f();
            var high=new Vector3f();
            cabin.worldToGrid.invertAffine(new Matrix4f()).transformAab(0,0,0,1,1,1,low,high);
            var tableLow=new Vector3f(low).add((float)offset.x,(float)offset.y,(float)offset.z);
            var tableHigh=new Vector3f(high).add((float)offset.x,(float)offset.y,(float)offset.z);
            for (var light:lights) {
                if (!withinRange(light.position(),light.lensRadius(),tableLow,tableHigh)) continue;
                selected.add(new Part(cabin,low,high));
                needed.put(cabin.volume,true);
                break;
            }
        }
        count=selected.size();
        if (count==0) return;
        if (!addresses.keySet().equals(needed.keySet())) {
            addresses.clear();
            voxels.clear();
            for (var part:selected) {
                var volume=part.cabin.volume;
                if (addresses.containsKey(volume)) continue;
                addresses.put(volume,voxels.texels());
                volume.appendPacked(voxels);
            }
            voxels.upload();
        }
        poses.clear();
        for (var part:selected) {
            var c=part.cabin;
            poses.vec(part.low.x,part.low.y,part.low.z,addresses.get(c.volume));
            poses.vec(part.high.x,part.high.y,part.high.z,OcclusionBodies.id(c.body));
            c.volume.appendDimensions(poses);
            var grid=c.worldToGrid;
            poses.vec(grid.m00(),grid.m10(),grid.m20(),Float.floatToRawIntBits(grid.m30()));
            poses.vec(grid.m01(),grid.m11(),grid.m21(),Float.floatToRawIntBits(grid.m31()));
            poses.vec(grid.m02(),grid.m12(),grid.m22(),Float.floatToRawIntBits(grid.m32()));
        }
        poses.upload();
    }

    private static boolean withinRange(Vector4f p,float lens,Vector3f low,Vector3f high) {
        float x=Math.max(0,Math.max(low.x-p.x,p.x-high.x));
        float y=Math.max(0,Math.max(low.y-p.y,p.y-high.y));
        float z=Math.max(0,Math.max(low.z-p.z,p.z-high.z));
        float reach=p.w+lens+.16f;
        return x*x+y*y+z*z<=reach*reach;
    }

    void close() {
        poses.close(); voxels.close(); addresses.clear(); count=0;
    }
}
