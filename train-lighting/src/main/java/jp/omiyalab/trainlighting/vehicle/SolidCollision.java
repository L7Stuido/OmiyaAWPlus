package jp.omiyalab.trainlighting.vehicle;

import moe.plushie.armourers_workshop.core.skin.door.PlayerSolid;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.BitSetDiscreteVoxelShape;
import java.util.ArrayList;
import java.util.List;

/** Separating-axis test against one 1/16 block voxel. Coordinates remain relative to the AW anchor. */
final class SolidCollision {
    final AABB bounds;
    private final List<Slab> planes = new ArrayList<>(13);
    private record Slab(Vec3 normal,double min,double max) {}

    SolidCollision(PlayerSolid shape) {
        var points=shape.corners();
        bounds=shape.bounds();
        Vec3 u=shape.b().subtract(shape.a()), v=shape.c().subtract(shape.a());
        Vec3 w=shape.d()==null ? shape.c().subtract(shape.b()) : shape.d().subtract(shape.a());
        axis(points,u.cross(v));
        if (shape.d()!=null) {axis(points,u.cross(w));axis(points,v.cross(w));}
        for (var edge:List.of(u,v,w)) {
            axis(points,new Vec3(0,edge.z,-edge.y));
            axis(points,new Vec3(-edge.z,0,edge.x));
            axis(points,new Vec3(edge.y,-edge.x,0));
        }
    }

    private void axis(Vec3[] points,Vec3 axis) {
        double length=axis.length();
        if (length<1e-9) return;
        var n=axis.scale(1/length);
        if (Math.max(Math.abs(n.x),Math.max(Math.abs(n.y),Math.abs(n.z)))>1-1e-10) return;
        double low=Double.POSITIVE_INFINITY, high=Double.NEGATIVE_INFINITY;
        for(var p:points) {double d=n.dot(p); low=Math.min(low,d); high=Math.max(high,d);}
        double half=(Math.abs(n.x)+Math.abs(n.y)+Math.abs(n.z))/32;
        planes.add(new Slab(n,low-half,high+half));
    }

    // Snap boundaries very close to the pixel grid to avoid a second layer along flat faces.
    private static int start(double p) {return Math.max(0,Math.min(16,(int)Math.floor(p*16+1e-5)));}
    private static int end(double p) {return Math.max(0,Math.min(16,(int)Math.ceil(p*16-1e-5)));}
    private static double upper(double lo,double hi) {return hi-lo<1e-6 ? hi+1e-5 : hi;}

    void fill(BitSetDiscreteVoxelShape bits,Vec3 offset) {
        int x0=start(bounds.minX+offset.x), x1=end(upper(bounds.minX,bounds.maxX)+offset.x);
        int y0=start(bounds.minY+offset.y), y1=end(upper(bounds.minY,bounds.maxY)+offset.y);
        int z0=start(bounds.minZ+offset.z), z1=end(upper(bounds.minZ,bounds.maxZ)+offset.z);
        for (int x=x0;x<x1;x++) for(int y=y0;y<y1;y++) for(int z=z0;z<z1;z++) {
            double px=(x+.5)/16-offset.x, py=(y+.5)/16-offset.y, pz=(z+.5)/16-offset.z;
            boolean inside=true;
            for(var p:planes) {
                double d=p.normal.x*px+p.normal.y*py+p.normal.z*pz;
                if(d<p.min+1e-9 || d>p.max-1e-9) {inside=false;break;}
            }
            if (inside) bits.fill(x,y,z);
        }
    }
}
