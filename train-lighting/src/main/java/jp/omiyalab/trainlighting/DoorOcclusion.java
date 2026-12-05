package jp.omiyalab.trainlighting;

import jp.omiyalab.omiyadoors.client.lighting.DoorLighting;
import jp.omiyalab.omiyadoors.client.lighting.DoorLighting.*;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4d;
import org.joml.Matrix4dc;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3f;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;

/** Shared source meshes stay on the GPU while only the camera-relative poses move. */
final class DoorOcclusion implements Backend {
    static final DoorOcclusion INSTANCE = new DoorOcclusion();
    final DoorTable poses = new DoorTable(), geometry = new DoorTable();
    private final LinkedHashMap<Instance, Door> doors = new LinkedHashMap<>();
    private final IdentityHashMap<Mesh, Shape> shapes = new IdentityHashMap<>();
    private final ArrayList<Door> active = new ArrayList<>();
    private boolean meshesDirty = true;
    int count;

    private static final class Bounds {
        final Vector3f lo = new Vector3f(), hi = new Vector3f();
        Bounds() { clear(); }
        void clear() { lo.set(Float.POSITIVE_INFINITY); hi.set(Float.NEGATIVE_INFINITY); }
        void include(Vertex v) {
            lo.min(new Vector3f(v.x(),v.y(),v.z()));
            hi.max(new Vector3f(v.x(),v.y(),v.z()));
        }
        boolean touches(double cx,double cy,double cz, float radius) {
            double x=Math.max(0,Math.max(lo.x-cx,cx-hi.x));
            double y=Math.max(0,Math.max(lo.y-cy,cy-hi.y));
            double z=Math.max(0,Math.max(lo.z-cz,cz-hi.z));
            return x*x+y*y+z*z <= radius*radius;
        }
    }

    private static final class Shape {
        final Mesh mesh;
        final Bounds bounds=new Bounds();
        final DoorMeshIndex index;
        int address, branchCount;
        Shape(Mesh mesh) {
            this.mesh=mesh;
            index=new DoorMeshIndex(mesh);
            for (var f:mesh.faces()) {
                bounds.include(f.a()); bounds.include(f.b()); bounds.include(f.c()); bounds.include(f.d());
            }
        }
    }

    private static final class Node {
        final Shape shape;
        final Matrix4f local=new Matrix4f(), inverse=new Matrix4f();
        final Bounds bounds=new Bounds();
        boolean visible;
        Node(Shape shape) { this.shape=shape; }
    }
    private static final class Door {
        java.util.UUID body;
        final Matrix4d root=new Matrix4d();
        final List<Node> nodes=new ArrayList<>();
        final Bounds bounds=new Bounds();
        int visibleNodes;
        boolean illuminated;
    }

    void install() {
        if (DoorLighting.backend()==null) DoorLighting.setBackend(this);
    }
    @Override public boolean enabled() {
        if (!net.irisshaders.iris.api.v0.IrisApi.getInstance().isShaderPackInUse()) return false;
        String name=net.irisshaders.iris.Iris.getCurrentPackName();
        return name!=null && name.toLowerCase(java.util.Locale.ROOT).contains("revelation");
    }
    @Override public void register(Instance id,List<Mesh> meshes) {
        Door door=new Door();
        door.body=id.body();
        for (Mesh mesh:meshes) {
            Shape shape=shapes.computeIfAbsent(mesh, Shape::new);
            door.nodes.add(new Node(shape));
        }
        doors.put(id,door);
        meshesDirty=true;
    }
    @Override public void updateNode(Instance id,int i,Matrix4fc matrix) {
        doors.get(id).nodes.get(i).local.set(matrix);
    }
    @Override public void updateRoot(Instance id,Matrix4dc matrix) { doors.get(id).root.set(matrix); }
    @Override public void release(Instance id) {
        doors.remove(id);
        meshesDirty=true;
    }

    void prepare(Vec3 camera) {
        install();
        active.clear();
        Matrix4d offset=new Matrix4d(), combined=new Matrix4d();
        for (Door door:doors.values()) {
            door.bounds.clear();
            door.illuminated=false;
            door.visibleNodes=0;
            offset.set(door.root);
            offset.m30(offset.m30()-camera.x).m31(offset.m31()-camera.y).m32(offset.m32()-camera.z);
            for (var node:door.nodes) {
                var bounds=node.shape.bounds;
                node.visible=!node.shape.mesh.faces().isEmpty();
                if (!node.visible) continue;
                combined.set(offset).mul(node.local);
                node.inverse.set(combined);
                if (Math.abs(node.inverse.determinant3x3()) < 1e-12f) { node.visible=false; continue; }
                node.inverse.transformAab(bounds.lo,bounds.hi,node.bounds.lo,node.bounds.hi);
                node.inverse.invertAffine();
                door.bounds.lo.min(node.bounds.lo);
                door.bounds.hi.max(node.bounds.hi);
                door.visibleNodes++;
            }
            if (door.visibleNodes>0) active.add(door);
        }
    }
    // Marks all illuminated doors. A light with no doors in reach can stay in the baked field.
    void selectWorldLights(WorldBlockLights lights) {
        for (var door:active) lights.include(door.bounds.lo,door.bounds.hi);
    }
    boolean intersects(Vec3 relative, float radius) {
        return intersects(relative.x,relative.y,relative.z,radius);
    }

    boolean intersects(Vec3 relative,float radius,LocalLights.Transform owner) {
        return intersects(relative.x,relative.y,relative.z,radius,owner);
    }

    boolean intersects(double x,double y,double z, float radius) {
        return intersects(x,y,z,radius,null);
    }

    private boolean intersects(double x,double y,double z,float radius,LocalLights.Transform owner) {
        boolean hit=false;
        for (Door door:active) {
            if (owner!=null && door.body!=null && !door.body.equals(owner.bodyId())) continue;
            if (!door.bounds.touches(x,y,z,radius)) continue;
            door.illuminated=true;
            hit=true;
        }
        return hit;
    }

    // Snapshot the same animated meshes as the shader in the cabin's frame. A rigid
    // vehicle and camera can move without invalidating the relative door pose.
    record FieldPose(Object door,DoorMeshIndex mesh,Matrix4f toNode,Vector3f lo,Vector3f hi) {}

    static int ownerId(FieldPose pose) {
        return pose.door instanceof Door door ? OcclusionBodies.id(door.body) : -1;
    }

    static boolean mountedOn(FieldPose pose,java.util.UUID body) {
        return body!=null && pose.door instanceof Door door && body.equals(door.body);
    }

    List<FieldPose> fieldPoses(Matrix4f cabinToWorld,Vector3f lo,Vector3f hi) {
        return fieldPoses(cabinToWorld,lo,hi,null);
    }
    List<FieldPose> fieldPoses(Matrix4f cabinToWorld,Vector3f lo,Vector3f hi,LocalLights.Transform owner) {
        if(active.isEmpty()) return List.of();
        var result=new ArrayList<FieldPose>();
        for(var door:active) {
            if (owner!=null && door.body!=null && !door.body.equals(owner.bodyId())) continue;
            if(!overlaps(door.bounds,lo,hi)) continue;
            for(var node:door.nodes) {
                if(!node.visible || !overlaps(node.bounds,lo,hi)) continue;
                var toNode=node.inverse.mul(cabinToWorld,new Matrix4f());
                var low=new Vector3f(); var high=new Vector3f();
                toNode.invertAffine(new Matrix4f()).transformAab(node.shape.bounds.lo,node.shape.bounds.hi,low,high);
                result.add(new FieldPose(door,node.shape.index,toNode,low,high));
            }
        }
        return result;
    }

    private static boolean overlaps(Bounds b,Vector3f lo,Vector3f hi) {
        return b.hi.x>=lo.x && b.lo.x<=hi.x && b.hi.y>=lo.y && b.lo.y<=hi.y && b.hi.z>=lo.z && b.lo.z<=hi.z;
    }

    static boolean samePoses(List<FieldPose> a,List<FieldPose> b) {
        if(a.size()!=b.size()) return false;
        for(int i=0;i<a.size();i++) {
            var left=a.get(i); var right=b.get(i);
            if(left.door!=right.door || left.mesh!=right.mesh || !sameNodePose(left.toNode,right.toNode)) return false;
        }
        return true;
    }

    private static boolean sameNodePose(Matrix4f baked,Matrix4f current) {
        // A door authored in model pixels multiplies small camera-relative translation
        // errors by 16. Compare against the baked transform in units of the input frame.
        for (int row=0;row<3;row++) {
            float scale=0;
            for (int col=0;col<3;col++) {
                float component=baked.get(col,row);
                if (Math.abs(current.get(col,row)-component)>.0001f) return false;
                scale+=Math.abs(component);
            }
            float tolerance=Math.max(.0001f,.00025f*scale);
            if (Math.abs(current.get(3,row)-baked.get(3,row))>tolerance) return false;
        }
        return true;
    }

    record LampBlocker(FieldPose pose,Vector3f localOrigin) {}
    static List<LampBlocker> blockers(List<FieldPose> poses,Vec3 p,float radius,Vector3f scale) {
        var result=new ArrayList<LampBlocker>();
        for(var pose:poses) {
            double dx=Math.max(0,Math.max(pose.lo.x-p.x,p.x-pose.hi.x))*scale.x;
            double dy=Math.max(0,Math.max(pose.lo.y-p.y,p.y-pose.hi.y))*scale.y;
            double dz=Math.max(0,Math.max(pose.lo.z-p.z,p.z-pose.hi.z))*scale.z;
            if(dx*dx+dy*dy+dz*dz<=radius*radius)
                result.add(new LampBlocker(pose,pose.toNode.transformPosition(p.toVector3f())));
        }
        return result;
    }

    static float fieldTransmission(List<LampBlocker> nodes,Vector3f ray,Vector3f scale,Vector3f origin,Vector3f delta) {
        float length=Vector3f.length(ray.x*scale.x,ray.y*scale.y,ray.z*scale.z);
        if(length<=.006f) return 1;
        Object previous=null;
        int opacity=0;
        float transmission=1;
        for(var blocker:nodes) {
            var pose=blocker.pose;
            if(pose.door!=previous) {
                transmission*=1-opacity/255f;
                previous=pose.door; opacity=0;
            }
            pose.toNode.transformDirection(ray,delta);
            origin.set(blocker.localOrigin).fma(.002f/length,delta);
            delta.mul(1-.006f/length);
            opacity=Math.max(opacity,pose.mesh.opacity(origin,delta));
            if(opacity==255) return 0;
        }
        return transmission*(1-opacity/255f);
    }

    private static int packAlpha(ByteBuffer a,int start) {
        int word=0;
        for (int j=0;j<4 && start+j<a.limit();j++) word |= (a.get(start+j)&255) << (j*8);
        return word;
    }
    private int storeMaterial(Material material) {
        ByteBuffer alpha=material.alpha();
        if (alpha==null) return 0;
        int address=geometry.texels();
        geometry.put(material.width(),material.height(),address+1,material.clamp()?1:0);
        for (int i=0;i<alpha.limit();i+=16)
            geometry.put(packAlpha(alpha,i),packAlpha(alpha,i+4),packAlpha(alpha,i+8),packAlpha(alpha,i+12));
        return address;
    }
    private void triangle(Vertex a,Vertex b,Vertex c,int mat) {
        geometry.vec(a.x(),a.y(),a.z(),mat);
        geometry.vec(b.x()-a.x(),b.y()-a.y(),b.z()-a.z(),Float.floatToRawIntBits(a.u()));
        geometry.vec(c.x()-a.x(),c.y()-a.y(),c.z()-a.z(),Float.floatToRawIntBits(a.v()));
        geometry.vec(b.u()-a.u(),b.v()-a.v(),c.u()-a.u(),Float.floatToRawIntBits(c.v()-a.v()));
    }
    private void rebuildMeshes() {
        var used=new IdentityHashMap<Mesh,Shape>();
        for (var door:doors.values()) for (var node:door.nodes) used.put(node.shape.mesh,node.shape);
        shapes.keySet().retainAll(used.keySet());
        geometry.clear();
        geometry.put(0,0,0,0); // address zero is the opaque material
        var materialIDs=new IdentityHashMap<Material,Integer>();
        // The source color ID includes its sampling mode and texture content.
        var sharedAlpha=new HashMap<net.minecraft.resources.ResourceLocation,Integer>();
        for (var shape:shapes.values()) for (var f:shape.mesh.faces())
            materialIDs.computeIfAbsent(f.material(),m -> sharedAlpha.computeIfAbsent(m.color(),id -> storeMaterial(m)));
        for (var shape:shapes.values()) {
            shape.address=geometry.texels();
            shape.branchCount=shape.index.branches.size();
            int triangleStart=shape.address+3*shape.branchCount;
            for (var branch:shape.index.branches) {
                geometry.vec(branch.lo.x,branch.lo.y,branch.lo.z,branch.end);
                geometry.vec(branch.hi.x,branch.hi.y,branch.hi.z,branch.count);
                geometry.put(triangleStart+4*branch.first,0,0,0);
            }
            for (var tri:shape.index.triangles)
                triangle(tri.a(),tri.b(),tri.c(),materialIDs.get(tri.material()));
        }
        geometry.upload();
        meshesDirty=false;
    }
    void upload() {
        if (meshesDirty) rebuildMeshes();
        int previousCount=count;
        count=0;
        poses.clear();
        float[] matrix=new float[16];
        for (var door:active) {
            if (!door.illuminated) continue;
            count++;
            writeBounds(door.bounds,door.visibleNodes,OcclusionBodies.id(door.body));
            for (var node:door.nodes) {
                if (!node.visible) continue;
                writeBounds(node.bounds,node.shape.address,node.shape.branchCount);
                node.inverse.get(matrix);
                for (int i=0;i<16;i+=4)
                    poses.vec(matrix[i],matrix[i+1],matrix[i+2],Float.floatToRawIntBits(matrix[i+3]));
            }
        }
        if (count>0 || previousCount>0 || poses.texture==0) poses.upload();
    }
    private void writeBounds(Bounds b,int first,int second) {
        poses.vec(b.lo.x,b.lo.y,b.lo.z,first);
        poses.vec(b.hi.x,b.hi.y,b.hi.z,second);
    }
    void closeTextures() {
        geometry.close();
        poses.close();
        count=0;
        active.clear();
        meshesDirty=true;
    }
}
