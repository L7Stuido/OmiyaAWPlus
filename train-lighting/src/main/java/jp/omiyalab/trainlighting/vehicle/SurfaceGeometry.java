package jp.omiyalab.trainlighting.vehicle;

import java.util.*;
import java.util.function.Consumer;
import moe.plushie.armourers_workshop.core.math.*;
import moe.plushie.armourers_workshop.core.skin.Skin;
import moe.plushie.armourers_workshop.core.skin.part.SkinPart;
import moe.plushie.armourers_workshop.core.skin.texture.SkinPaintTypes;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import static jp.omiyalab.trainlighting.vehicle.VehicleDoorModel.Node;

/** Rest-space triangles shared by all instances of a skin. Separate trees for moving bones. */
final class SurfaceGeometry {
    static final int DENY=1, SNOW=2, DRY=4, DUST=8, LOWER=16, BOGIE=32, HEAT=64, WIPER=128, GLASS=256;
    private static final Map<Skin,SurfaceGeometry> CACHE=new WeakHashMap<>();
    final List<Face> faces=new ArrayList<>();
    final List<Region> regions=new ArrayList<>();
    final Region fixed=new Region(List.of());
    AABB bounds;

    static synchronized void discardUnused() { CACHE.clear(); }

    static synchronized SurfaceGeometry get(Skin skin) {
        return CACHE.computeIfAbsent(skin,SurfaceGeometry::new);
    }

    private SurfaceGeometry(Skin skin) {
        this(skin, null);
    }

    SurfaceGeometry(Skin skin,List<moe.plushie.armourers_workshop.core.skin.geometry.SkinGeometryFace> sources) {
        regions.add(fixed);
        collect(skin.parts(),List.of(),fixed,0,sources);
        for (var region:regions) {
            if (region.faces.isEmpty()) continue;
            region.root=new Branch(region.faces);
            bounds=bounds==null ? region.root.box : bounds.minmax(region.root.box);
        }
    }

    static final class Region {
        final List<Node> chain;
        final List<Face> faces=new ArrayList<>();
        Branch root;
        Region(List<Node> chain) { this.chain=chain; }

        OpenMatrix4f motion(PlacedDoors vehicle,double tick) {
            if (chain.isEmpty() || vehicle==null) return null;
            for (int i=chain.size()-1;i>=0;i--) {
                var id=chain.get(i).id();
                if (id==null) continue;
                for (var spec:vehicle.model.doors.values()) {
                    if (!spec.roles().containsKey(id)) continue;
                    String door=spec.door().id();
                    var pose=vehicle.model.partPose(chain,spec,vehicle.state.progress(door,tick),
                            vehicle.state.closing(door),OpenVector3f.ZERO).last().pose();
                    var inverse=VehicleDoorModel.restPose(chain).last().pose();
                    inverse.invert();
                    pose.multiply(inverse);
                    return pose;
                }
            }
            return null;
        }
    }

    record Face(int id,Region region,Vec3 a,Vec3 b,Vec3 c,Vec3 normal,AABB bounds,int flags) {
        double distance(Vec3 from,Vec3 delta) {
            var u=b.subtract(a);
            var v=c.subtract(a);
            var p=delta.cross(v);
            double det=u.dot(p);
            if (Math.abs(det)<1e-12) return Double.POSITIVE_INFINITY;
            var rel=from.subtract(a);
            double x=rel.dot(p)/det;
            if (x< -1e-6 || x>1.000001) return Double.POSITIVE_INFINITY;
            var q=rel.cross(u);
            double y=delta.dot(q)/det;
            if (y< -1e-6 || x+y>1.000001) return Double.POSITIVE_INFINITY;
            double t=v.dot(q)/det;
            return t>=0 && t<=1 ? t : Double.POSITIVE_INFINITY;
        }
    }

    static final class Branch {
        final AABB box;
        Branch left,right;
        List<Face> leaves;

        Branch(List<Face> members) {
            AABB size=members.getFirst().bounds;
            for (var face:members) size=size.minmax(face.bounds);
            box=size.inflate(1e-5);
            if (members.size()<=12) { leaves=List.copyOf(members); return; }
            int axis=size.getXsize()>=size.getYsize() ? 0 : 1;
            if (Math.max(size.getXsize(),size.getYsize())<size.getZsize()) axis=2;
            int split=axis;
            members.sort(Comparator.comparingDouble(f -> switch (split) {
                case 0 -> f.a.x+f.b.x+f.c.x;
                case 1 -> f.a.y+f.b.y+f.c.y;
                default -> f.a.z+f.b.z+f.c.z;
            }));
            int mid=members.size()/2;
            left=new Branch(members.subList(0,mid));
            right=new Branch(members.subList(mid,members.size()));
        }

        void visit(AABB area,Consumer<Face> action) {
            if (!box.intersects(area)) return;
            if (leaves!=null) {
                for (var face:leaves) if (area.intersects(face.bounds)) action.accept(face);
            } else {
                left.visit(area,action);
                right.visit(area,action);
            }
        }
    }

    static Vec3 apply(OpenMatrix4f matrix,Vec3 p) {
        if (matrix==null) return p;
        var v=new OpenVector3f((float)p.x,(float)p.y,(float)p.z).transforming(matrix);
        return new Vec3(v.x(),v.y(),v.z());
    }

    static int flags(String name,int flags) {
        if (name.contains("可涂鸦")) flags&=~DENY;
        if (name.contains("禁止涂鸦")) flags|=DENY;
        if (name.contains("易积雪")) flags|=SNOW;
        if (name.contains("不积雪")) flags|=DRY;
        if (name.contains("易积灰")) flags|=DUST;
        if (name.contains("车底")) flags|=LOWER;
        if (name.contains("转向架")) flags|=BOGIE;
        if (name.contains("加热")) flags|=HEAT;
        if (name.contains("雨刷区域")) flags|=WIPER;
        if (name.contains("玻璃") || name.toLowerCase(Locale.ROOT).contains("glazing")) flags|=GLASS;
        return flags;
    }

    final java.util.IdentityHashMap<moe.plushie.armourers_workshop.core.skin.geometry.SkinGeometryFace,Integer> cabinLight = new java.util.IdentityHashMap<>();
    final java.util.IdentityHashMap<moe.plushie.armourers_workshop.core.skin.geometry.SkinGeometryFace,SkinPart> faceParts = new java.util.IdentityHashMap<>();

    private void collect(List<SkinPart> parts,List<Node> parent,Region inherited,int mask,List<moe.plushie.armourers_workshop.core.skin.geometry.SkinGeometryFace> sources) {
        for (var part:parts) {
            var chain=new ArrayList<>(parent);
            var id=(String)part.properties().get("omiya:blockbench_node");
            chain.add(new Node(id,part));
            var region=inherited;
            if (part.properties().containsKey("omiya:blockbench_tracks")) {
                region=new Region(chain);
                regions.add(region);
            }
            int partFlags=flags(Objects.toString(part.name(),""),mask);
            var names=part.properties().get("omiya:surface_names");
            var lights=part.properties().get("omiya:cabin_light");
            var base=VehicleDoorModel.restPose(chain).last().pose();
            int index=0;
            for (var geometry:part.geometries()) {
                int flags=partFlags;
                if (names instanceof List<?> list && index<list.size())
                    flags=flags(Objects.toString(list.get(index),""),flags);
                String encoded=sources!=null && lights instanceof List<?> values && index<values.size()
                        && values.get(index) instanceof String value && value.length()==12
                        && value.chars().allMatch(java.util.HexFormat::isHexDigit) ? value : null;
                index++;
                for (var face:geometry.faces()) {
                    if (!face.isVisible()) continue;
                    if (sources!=null) faceParts.put(face,part);
                    if (encoded!=null && face instanceof moe.plushie.armourers_workshop.core.skin.geometry.cube.SkinCubeFace cube) {
                        int start=cube.direction().ordinal()*2;
                        int light=Integer.parseInt(encoded,start,start+2,16);
                        if (light>0) cabinLight.put(face,light);
                    }
                    var stack=new OpenPoseStack();
                    face.transform().apply(stack);
                    var matrix=base.copy();
                    matrix.multiply(stack.last().pose());
                    Vec3 a=null,b=null;
                    for (var vertex:face.vertices()) {
                        if (vertex.color().paintType()==SkinPaintTypes.NONE) continue;
                        var p=vertex.position().transforming(matrix);
                        var c=new Vec3(p.x(),p.y(),p.z());
                        if (!Double.isFinite(c.lengthSqr())) continue;
                        if (a==null) { a=c; continue; }
                        if (b!=null) {
                            var cross=b.subtract(a).cross(c.subtract(a));
                            if (cross.lengthSqr()>1e-18) {
                                var box=new AABB(a,b).minmax(new AABB(c,c)).inflate(1e-6);
                                var tri=new Face(faces.size(),region,a,b,c,cross.scale(1/cross.length()),box,flags);
                                if (sources!=null) sources.add(face);
                                faces.add(tri);
                                region.faces.add(tri);
                            }
                        }
                        b=c;
                    }
                }
            }
            collect(part.children(),chain,region,partFlags,sources);
        }
    }
}
