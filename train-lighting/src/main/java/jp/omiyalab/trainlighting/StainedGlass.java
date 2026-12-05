package jp.omiyalab.trainlighting;

import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;

/** Actual occupied glass parts in their block-local frame, shared by the GPU and model bake. */
final class StainedGlass {
    static final StainedGlass INSTANCE = new StainedGlass();
    private static final int GROUP = 8;
    private record Key(LocalLights.Transform body, BlockPos storage, int dye) {}
    private static final class Part {
        final Key key;
        final Matrix4f inverse;
        final List<AABB> boxes = new ArrayList<>();
        final Vector3f low = new Vector3f(Float.POSITIVE_INFINITY);
        final Vector3f high = new Vector3f(Float.NEGATIVE_INFINITY);
        final Vector3f tint;
        Part(Key key, Matrix4f matrix) {
            this.key = key;
            inverse = matrix.invertAffine(new Matrix4f());
            int rgb = key.dye;
            // The dye swatch selects a transmitting channel. A clear component lets other
            // wavelengths through, so a single coloured pane still passes mixed cabin light.
            tint = new Vector3f(channel(rgb>>16),channel(rgb>>8),channel(rgb));
        }
        private static float channel(int value) { return .16f + .80f*((value&255)/255f); }
    }
    final DoorTable table = new DoorTable();
    private final LinkedHashMap<Key,Part> parts = new LinkedHashMap<>();
    private Vec3 camera = Vec3.ZERO;
    private float partial;
    int count;
    void begin(Vec3 eye,float tick) {
        camera=eye;
        partial=tick;
        parts.clear();
        count=0;
    }
    void add(LocalLights.Transform body, BlockPos storage, List<AABB> boxes, int dyeRgb) {
        if (boxes.isEmpty()) return;
        Key key=new Key(body,storage.immutable(),dyeRgb & 0xffffff);
        Part part=parts.get(key);
        Matrix4f matrix;
        if (part==null) {
            var origin=Vec3.atLowerCornerOf(storage);
            var world=body.point(origin,partial);
            var x=body.point(origin.add(1,0,0),partial).subtract(world);
            var y=body.point(origin.add(0,1,0),partial).subtract(world);
            var z=body.point(origin.add(0,0,1),partial).subtract(world);
            var offset=world.subtract(camera);
            matrix=new Matrix4f((float)x.x,(float)x.y,(float)x.z,0,(float)y.x,(float)y.y,(float)y.z,0,
                    (float)z.x,(float)z.y,(float)z.z,0,(float)offset.x,(float)offset.y,(float)offset.z,1);
            if (Math.abs(matrix.determinant3x3()) < 1e-12f) return;
            part=new Part(key,matrix);
            parts.put(key,part);
        } else matrix=part.inverse.invertAffine(new Matrix4f());
        var lo=new Vector3f(); var hi=new Vector3f();
        for (AABB box:boxes) {
            if (box.minX>=box.maxX || box.minY>=box.maxY || box.minZ>=box.maxZ || part.boxes.contains(box)) continue;
            part.boxes.add(box);
            matrix.transformAab((float)box.minX,(float)box.minY,(float)box.minZ,
                    (float)box.maxX,(float)box.maxY,(float)box.maxZ,lo,hi);
            part.low.min(lo); part.high.max(hi);
        }
    }
    boolean intersects(Vec3 center,float radius) {
        return intersects(center,radius,null);
    }
    boolean intersects(Vec3 center,float radius,LocalLights.Transform owner) {
        for (var part:parts.values()) {
            if (!LocalLights.allowsOccluder(owner,part.key.body)) continue;
            double x=Math.max(0,Math.max(part.low.x-center.x,center.x-part.high.x));
            double y=Math.max(0,Math.max(part.low.y-center.y,center.y-part.high.y));
            double z=Math.max(0,Math.max(part.low.z-center.z,center.z-part.high.z));
            if(x*x+y*y+z*z <= radius*radius) return true;
        }
        return false;
    }
    void selectWorldLights(WorldBlockLights lights) {
        for (var part:parts.values()) lights.include(part.low,part.high);
    }
    void upload() {
        if (parts.isEmpty() && table.texture!=0) { count=0; return; }
        table.clear();
        var ordered=new ArrayList<>(parts.values());
        ordered.removeIf(part->part.boxes.isEmpty());
        ordered.sort(Comparator.comparingDouble((Part p)->p.low.x).thenComparingDouble(p->p.low.z));
        count=ordered.size();
        float[] columns=new float[16];
        for(int i=0;i<count;i+=GROUP) {
            int end=Math.min(count,i+GROUP);
            var lo=new Vector3f(Float.POSITIVE_INFINITY);
            var hi=new Vector3f(Float.NEGATIVE_INFINITY);
            int texels=2;
            for(int j=i;j<end;j++) {
                var p=ordered.get(j);
                lo.min(p.low); hi.max(p.high);
                texels+=7+2*p.boxes.size();
            }
            table.vec(lo.x,lo.y,lo.z,table.texels()+texels);
            table.vec(hi.x,hi.y,hi.z,end-i);
            for(int j=i;j<end;j++) {
                var p=ordered.get(j);
                table.vec(p.low.x,p.low.y,p.low.z,p.boxes.size());
                table.vec(p.high.x,p.high.y,p.high.z,OcclusionBodies.id(p.key.body));
                table.vec(p.tint.x,p.tint.y,p.tint.z,0);
                p.inverse.get(columns);
                for(int k=0;k<16;k+=4)
                    table.vec(columns[k],columns[k+1],columns[k+2],Float.floatToRawIntBits(columns[k+3]));
                for(var b:p.boxes) {
                    table.vec((float)b.minX,(float)b.minY,(float)b.minZ,0);
                    table.vec((float)b.maxX,(float)b.maxY,(float)b.maxZ,0);
                }
            }
        }
        table.upload();
    }
    void close() { parts.clear(); count=0; table.close(); }

    record FieldPart(BlockPos pos,int dye,Matrix4f toBlock,List<AABB> boxes,Vector3f tint,LocalLights.Transform body) {
        FieldPart(BlockPos pos,int dye,Matrix4f toBlock,List<AABB> boxes,Vector3f tint) {
            this(pos,dye,toBlock,boxes,tint,null);
        }
    }
    List<FieldPart> fieldParts(Matrix4f cabinToWorld,Vector3f lo,Vector3f hi) {
        return fieldParts(cabinToWorld,lo,hi,null);
    }
    List<FieldPart> fieldParts(Matrix4f cabinToWorld,Vector3f lo,Vector3f hi,LocalLights.Transform owner) {
        if (parts.isEmpty()) return List.of();
        var selected=new ArrayList<FieldPart>();
        for (var part:parts.values()) {
            if (!LocalLights.allowsOccluder(owner,part.key.body)) continue;
            if (part.low.x>hi.x || part.low.y>hi.y || part.low.z>hi.z ||
                part.high.x<lo.x || part.high.y<lo.y || part.high.z<lo.z) continue;
            selected.add(new FieldPart(part.key.storage,part.key.dye,part.inverse.mul(cabinToWorld,new Matrix4f()),
                    List.copyOf(part.boxes),part.tint,part.key.body));
        }
        return selected;
    }
    static boolean same(List<FieldPart> a,List<FieldPart> b) {
        if(a.size()!=b.size()) return false;
        for(int i=0;i<a.size();i++) {
            var p=a.get(i); var q=b.get(i);
            if(p.dye!=q.dye || !p.pos.equals(q.pos) || !p.boxes.equals(q.boxes) || !p.toBlock.equals(q.toBlock,.0001f))
                return false;
        }
        return true;
    }
    record LampPart(FieldPart part,Vector3f origin) {}
    static List<LampPart> near(List<FieldPart> glass,Vec3 lamp,float radius,Vector3f scale) {
        var selected=new ArrayList<LampPart>();
        var lo=new Vector3f(); var hi=new Vector3f();
        Vector3f p=lamp.toVector3f();
        for(var part:glass) {
            var world=part.toBlock.invertAffine(new Matrix4f());
            for(var b:part.boxes) {
                world.transformAab((float)b.minX,(float)b.minY,(float)b.minZ,(float)b.maxX,(float)b.maxY,(float)b.maxZ,lo,hi);
                float x=Math.max(0,Math.max(lo.x-p.x,p.x-hi.x))*scale.x;
                float y=Math.max(0,Math.max(lo.y-p.y,p.y-hi.y))*scale.y;
                float z=Math.max(0,Math.max(lo.z-p.z,p.z-hi.z))*scale.z;
                if (x*x+y*y+z*z<=radius*radius) {
                    selected.add(new LampPart(part,part.toBlock.transformPosition(p,new Vector3f())));
                    break;
                }
            }
        }
        return selected;
    }
    static void transmit(List<LampPart> parts,Vector3f ray,float length,Vector3f scratch,Vector3f rgb) {
        if(length<=.006f) return;
        for(var lamp:parts) {
            var part=lamp.part;
            part.toBlock.transformDirection(ray,scratch);
            for(var box:part.boxes) if(intersects(box,lamp.origin,scratch,length)) {
                rgb.mul(part.tint);
                break;
            }
        }
    }
    private static boolean intersects(AABB b,Vector3f p,Vector3f d,float length) {
        double near=.002/length,far=1.-.004/length;
        for(int k=0;k<3;k++) {
            double lo=k==0?b.minX:k==1?b.minY:b.minZ,hi=k==0?b.maxX:k==1?b.maxY:b.maxZ;
            float a=p.get(k),v=d.get(k);
            if(Math.abs(v)<1e-8f) { if(a<lo || a>=hi) return false; continue; }
            double t0=(lo-a)/v,t1=(hi-a)/v;
            near=Math.max(near,Math.min(t0,t1)); far=Math.min(far,Math.max(t0,t1));
            if(near>=far) return false;
        }
        return true;
    }
}
