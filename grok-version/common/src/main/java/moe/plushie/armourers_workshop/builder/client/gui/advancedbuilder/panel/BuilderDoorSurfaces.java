package moe.plushie.armourers_workshop.builder.client.gui.advancedbuilder.panel;

import moe.plushie.armourers_workshop.api.core.math.ITransform;
import moe.plushie.armourers_workshop.core.math.OpenMatrix4f;
import moe.plushie.armourers_workshop.core.math.OpenPoseStack;
import moe.plushie.armourers_workshop.core.math.OpenVector3f;
import moe.plushie.armourers_workshop.core.skin.part.SkinPart;
import moe.plushie.armourers_workshop.core.skin.texture.SkinPaintTypes;
import moe.plushie.armourers_workshop.core.skin.door.PlayerSolid;
import moe.plushie.armourers_workshop.core.client.render.element.ShapeElement;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.*;

/** Geometry for the builder's focused door. Triangles stay in part coordinates while the user operates the preview. */
final class BuilderDoorSurfaces {
    record Ray(Vec3 start, Vec3 end) {}
    record Hit(String node, double time) {}
    private record Triangle(Vec3 first, Vec3 edge1, Vec3 edge2) {}
    private record Surface(String node, OpenMatrix4f document, List<SkinPart> chain, AABB bounds, List<Triangle> faces) {}
    private final List<Surface> surfaces = new ArrayList<>();
    private record Marked(OpenMatrix4f document,List<SkinPart> chain,List<PlayerSolid> shapes) {}
    private final List<Marked> marked=new ArrayList<>();
    private final List<Surface> selectable = new ArrayList<>();
    private final Map<SkinPart,ITransform> poses = new IdentityHashMap<>();

    void add(List<SkinPart> parts, OpenMatrix4f document, Set<String> targets) {
        for (var part : parts) collect(part, document, targets, null, new ArrayList<>());
    }

    private void collect(SkinPart part, OpenMatrix4f document, Set<String> targets, String node, List<SkinPart> chain) {
        if (part.properties().get("omiya:blockbench_node") instanceof String id && targets.contains(id)) node = id;
        chain.add(part);
        if (node!=null) {
            var solids=PlayerSolid.read(part);
            if (!solids.isEmpty()) marked.add(new Marked(document,List.copyOf(chain),solids));
        }
        AABB bounds = null;
        var triangles = new ArrayList<Triangle>();
        for (var geometry : part.geometries()) for (var face : geometry.faces()) {
            if (!face.isVisible()) continue;
            var pose = new OpenPoseStack();
            face.transform().apply(pose);
            Vec3 first = null, previous = null;
            for (var vertex : face.vertices()) {
                if (vertex.color().paintType() == SkinPaintTypes.NONE) continue;
                var p = vertex.position().transforming(pose.last().pose());
                var point = new Vec3(p.x(), p.y(), p.z());
                if (!Double.isFinite(point.lengthSqr())) continue;
                bounds = include(bounds, point);
                if (first == null) first = point;
                else {
                    if (previous != null) triangles.add(new Triangle(first, previous.subtract(first), point.subtract(first)));
                    previous = point;
                }
            }
        }
        if (!triangles.isEmpty()) {
            var surface = new Surface(node, document, List.copyOf(chain), bounds, triangles);
            surfaces.add(surface);
            if (node != null) selectable.add(surface);
        }
        for (var child : part.children()) collect(child, document, targets, node, chain);
        chain.removeLast();
    }

    void pose(SkinPart part, ITransform transform) {
        poses.put(part, transform);
    }

    Map<String,AABB> bounds() {
        var result = new LinkedHashMap<String,AABB>();
        for (var face : selectable) {
            var matrix = transform(face);
            AABB box = null;
            for (int mask=0; mask<8; mask++) {
                var b=face.bounds;
                var corner=new Vec3((mask&1)==0?b.minX:b.maxX,(mask&2)==0?b.minY:b.maxY,(mask&4)==0?b.minZ:b.maxZ);
                box=include(box,point(matrix,corner));
            }
            result.merge(face.node,box,AABB::minmax);
        }
        return result;
    }

    Hit pick(Ray ray) {
        Hit closest=null;
        // Unassigned parts are opaque obstacles for selection on both sides of the train.
        for (var surface : surfaces) {
            var inverse=transform(surface);
            inverse.invert();
            var start=point(inverse,ray.start); var end=point(inverse,ray.end);
            var box=surface.bounds.inflate(.0001);
            if (!box.contains(start) && box.clip(start,end).isEmpty()) continue;
            var direction=end.subtract(start);
            for (var triangle:surface.faces) {
                var h=direction.cross(triangle.edge2);
                var det=triangle.edge1.dot(h);
                if (Math.abs(det)<1e-12) continue;
                var s=start.subtract(triangle.first);
                double u=s.dot(h)/det;
                if (u<0 || u>1) continue;
                var q=s.cross(triangle.edge1);
                double v=direction.dot(q)/det;
                if (v<0 || u+v>1) continue;
                double t=triangle.edge2.dot(q)/det;
                if (t>=0 && t<=1 && (closest==null || t<closest.time-1e-8
                        || (Math.abs(t-closest.time)<=1e-8 && closest.node==null && surface.node!=null)))
                    closest=new Hit(surface.node,t);
            }
        }
        return closest!=null && closest.node!=null ? closest : null;
    }

    boolean hasMarked() { return !marked.isEmpty(); }

    void drawMarked(java.util.function.Consumer<ShapeElement> draw) {
        for (var group:marked) {
            var matrix=transform(group.document,group.chain);
            for (var solid:group.shapes) {
                var p=solid.transform(matrix).corners();
                if(p.length==3) {
                    line(draw,p[0],p[1]); line(draw,p[1],p[2]); line(draw,p[2],p[0]);
                    for (int i=1;i<4;i++) line(draw,p[0].lerp(p[1],i*.25),p[0].lerp(p[2],i*.25));
                    continue;
                }
                for (int i=0;i<8;i++) for(int axis=1;axis<=4;axis*=2)
                    if((i&axis)==0) line(draw,p[i],p[i|axis]);
                // Hatch the six faces in their own coordinate frames so stripes turn with the leaf.
                for(int normal=1;normal<=4;normal*=2) {
                    int u=normal==1 ? 2 : 1, v=7^normal^u;
                    for(int origin:new int[]{0,normal}) {
                        var a=p[origin]; var b=p[origin|u]; var c=p[origin|v]; var d=p[origin|u|v];
                        int count=Math.clamp((int)Math.ceil(Math.min(a.distanceTo(b),a.distanceTo(c))/3),2,10);
                        line(draw,b,c);
                        for(int i=1;i<count;i++) {
                            double f=(double)i/count;
                            line(draw,a.lerp(b,f),a.lerp(c,f));
                            line(draw,d.lerp(b,f),d.lerp(c,f));
                        }
                    }
                }
            }
        }
    }

    private static void line(java.util.function.Consumer<ShapeElement> draw,Vec3 a,Vec3 b) {
        draw.accept(ShapeElement.line((float)a.x,(float)a.y,(float)a.z,(float)b.x,(float)b.y,(float)b.z,
                0xffffd52f,moe.plushie.armourers_workshop.core.client.other.SkinRenderTypes.HIGHLIGHTED_LINES));
    }

    private OpenMatrix4f transform(Surface surface) { return transform(surface.document,surface.chain); }
    private OpenMatrix4f transform(OpenMatrix4f document,List<SkinPart> chain) {
        var matrix=new OpenPoseStack();
        matrix.multiply(document);
        for (var part:chain) poses.getOrDefault(part,part.transform()).apply(matrix);
        return matrix.last().pose();
    }

    private static AABB include(AABB box, Vec3 p) {
        return box==null?new AABB(p,p):box.minmax(new AABB(p,p));
    }

    private static Vec3 point(OpenMatrix4f matrix,Vec3 point) {
        var vector=new OpenVector3f((float)point.x,(float)point.y,(float)point.z).transforming(matrix);
        return new Vec3(vector.x(),vector.y(),vector.z());
    }
}
