package jp.omiyalab.trainlighting;

import jp.omiyalab.omiyadoors.client.lighting.DoorLighting.Material;
import jp.omiyalab.omiyadoors.client.lighting.DoorLighting.Mesh;
import jp.omiyalab.omiyadoors.client.lighting.DoorLighting.Vertex;
import org.joml.Vector3f;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;

/** Immutable mesh-local BVH, in preorder. A rejected branch jumps directly to its end. */
final class DoorMeshIndex {
    private static final int LEAF_SIZE=8;
    record Triangle(Vertex a,Vertex b,Vertex c,Material material) {
        float twiceArea() {
            return new Vector3f(b.x()-a.x(),b.y()-a.y(),b.z()-a.z())
                    .cross(c.x()-a.x(),c.y()-a.y(),c.z()-a.z()).length();
        }
        private float center(int axis) {
            return switch(axis) {
                case 0 -> a.x()+b.x()+c.x();
                case 1 -> a.y()+b.y()+c.y();
                default -> a.z()+b.z()+c.z();
            };
        }

        int opacity(Vector3f origin,Vector3f ray) {
            return intersect(origin,ray,null);
        }
        int intersect(Vector3f origin,Vector3f ray,java.util.function.DoubleConsumer distance) {
            float ex=b.x()-a.x(),ey=b.y()-a.y(),ez=b.z()-a.z();
            float fx=c.x()-a.x(),fy=c.y()-a.y(),fz=c.z()-a.z();
            float px=ray.y*fz-ray.z*fy,py=ray.z*fx-ray.x*fz,pz=ray.x*fy-ray.y*fx;
            float det=ex*px+ey*py+ez*pz;
            if (det*det<=1e-14f*(ex*ex+ey*ey+ez*ez)*(px*px+py*py+pz*pz)) return 0;
            float ox=origin.x-a.x(),oy=origin.y-a.y(),oz=origin.z-a.z();
            float u=(ox*px+oy*py+oz*pz)/det;
            if (u<0 || u>1) return 0;
            float qx=oy*ez-oz*ey,qy=oz*ex-ox*ez,qz=ox*ey-oy*ex;
            float v=(ray.x*qx+ray.y*qy+ray.z*qz)/det;
            float t=(fx*qx+fy*qy+fz*qz)/det;
            if (v<0 || u+v>1 || t<=0 || t>=1) return 0;
            if(distance!=null) distance.accept(t);
            return material.opacity(a.u()+u*(b.u()-a.u())+v*(c.u()-a.u()),
                    a.v()+u*(b.v()-a.v())+v*(c.v()-a.v()));
        }
    }
    static final class Branch {
        final Vector3f lo=new Vector3f(Float.POSITIVE_INFINITY),hi=new Vector3f(Float.NEGATIVE_INFINITY);
        int first, count, end;
        void include(Vertex v) {
            lo.set(Math.min(lo.x,v.x()),Math.min(lo.y,v.y()),Math.min(lo.z,v.z()));
            hi.set(Math.max(hi.x,v.x()),Math.max(hi.y,v.y()),Math.max(hi.z,v.z()));
        }
        boolean intersects(Vector3f p,float rx,float ry,float rz) {
            float x0=(lo.x-.0001f-p.x)*rx,x1=(hi.x+.0001f-p.x)*rx;
            float y0=(lo.y-.0001f-p.y)*ry,y1=(hi.y+.0001f-p.y)*ry;
            float z0=(lo.z-.0001f-p.z)*rz,z1=(hi.z+.0001f-p.z)*rz;
            float near=Math.max(0,Math.max(Math.min(x0,x1),Math.max(Math.min(y0,y1),Math.min(z0,z1))));
            float far=Math.min(1,Math.min(Math.max(x0,x1),Math.min(Math.max(y0,y1),Math.max(z0,z1))));
            return near<=far;
        }
    }
    final Triangle[] triangles;
    final ArrayList<Branch> branches=new ArrayList<>();
    DoorMeshIndex(Mesh mesh) {
        var all=new ArrayList<Triangle>();
        for (var face:mesh.faces()) {
            all.add(new Triangle(face.a(),face.b(),face.c(),face.material()));
            if (!face.c().equals(face.d())) all.add(new Triangle(face.a(),face.c(),face.d(),face.material()));
        }
        triangles=all.toArray(Triangle[]::new);
        if (triangles.length<=LEAF_SIZE) {
            if (triangles.length>0) build(0,triangles.length);
            return;
        }
        // Large panel faces intercept most rays. Keep them together ahead of smaller
        // details; splitting them by centroid distributes overlapping planes badly.
        var bounds=new Branch();
        var areas=new java.util.IdentityHashMap<Triangle,Float>();
        for (Triangle tri:triangles) {
            bounds.include(tri.a); bounds.include(tri.b); bounds.include(tri.c);
            areas.put(tri,tri.twiceArea());
        }
        var span=new Vector3f(bounds.hi).sub(bounds.lo);
        float threshold=.6f*Math.max(span.x*span.y,Math.max(span.y*span.z,span.x*span.z));
        int broad=0;
        for (int i=0;i<triangles.length && broad<LEAF_SIZE;i++) {
            if (areas.get(triangles[i])<threshold) continue;
            Triangle tmp=triangles[broad]; triangles[broad++]=triangles[i]; triangles[i]=tmp;
        }
        if (broad>0) build(0,broad);
        if (broad<triangles.length) build(broad,triangles.length);
    }
    private void build(int from,int to) {
        var branch=new Branch();
        branches.add(branch);
        for (int i=from;i<to;i++) {
            var t=triangles[i];
            branch.include(t.a()); branch.include(t.b()); branch.include(t.c());
        }
        if (to-from<=LEAF_SIZE) {
            branch.first=from;
            branch.count=to-from;
        } else {
            int axis=new Vector3f(branch.hi).sub(branch.lo).maxComponent();
            Arrays.sort(triangles,from,to,Comparator.comparingDouble(t->t.center(axis)));
            int middle=from+(to-from)/2;
            build(from,middle);
            build(middle,to);
        }
        branch.end=branches.size();
    }
    int opacity(Vector3f origin,Vector3f ray) {
        float rx=reciprocal(ray.x), ry=reciprocal(ray.y), rz=reciprocal(ray.z);
        int result=0;
        for(int i=0;i<branches.size();) {
            var b=branches.get(i++);
            if (!b.intersects(origin,rx,ry,rz)) { i=b.end; continue; }
            for(int j=b.first;j<b.first+b.count;j++) {
                result=Math.max(result,triangles[j].opacity(origin,ray));
                if(result==255) return result;
            }
        }
        return result;
    }
    void hits(Vector3f origin,Vector3f ray,FixedLampBake.Events events,int group,float radius) {
        float rx=reciprocal(ray.x), ry=reciprocal(ray.y), rz=reciprocal(ray.z);
        for(int i=0;i<branches.size();) {
            var b=branches.get(i++);
            if (!b.intersects(origin,rx,ry,rz)) { i=b.end; continue; }
            for(int j=b.first;j<b.first+b.count;j++) {
                int alpha=triangles[j].intersect(origin,ray,events);
                if(alpha>0) events.door(events.hitFraction*radius,alpha,group);
            }
        }
    }
    private static float reciprocal(float v) {
        return (v<0?-1f:1f)/Math.max(1e-12f,Math.abs(v));
    }
}
