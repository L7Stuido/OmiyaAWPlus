package jp.omiyalab.trainlighting.vehicle;

import moe.plushie.armourers_workshop.core.skin.door.PlayerSolid;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** A cushion in anchor-relative block units. Inverse basis keeps picking exact on rotated cushions. */
record SeatCube(Vec3 top, AABB bounds, Vec3 origin, Vec3 x, Vec3 y, Vec3 z) {
    // Upholstery and covers can extend past the physical pad by half a BB pixel.
    private static final double COVER = .5 / 16;

    static SeatCube from(PlayerSolid box) {
        Vec3 a = box.a();
        Vec3 u = box.b().subtract(a);
        Vec3 v = box.c().subtract(a);
        Vec3 w = box.d().subtract(a);
        double determinant = u.dot(v.cross(w));
        if (!Double.isFinite(determinant) || Math.abs(determinant) < 1e-12) return null;
        // BB and AW use opposite Y directions. Select the upper of the two seat faces.
        Vec3 top = a.add(u.add(w).scale(.5));
        if (v.y > 0) top = top.add(v);
        double scale = 1 / determinant;
        return new SeatCube(top,box.bounds(),a,v.cross(w).scale(scale),w.cross(u).scale(scale),u.cross(v).scale(scale));
    }

    private Vec3 local(Vec3 point) {
        Vec3 delta = point.subtract(origin);
        return new Vec3(x.dot(delta),y.dot(delta),z.dot(delta));
    }

    double intersect(Vec3 from, Vec3 to) {
        var broad = bounds.inflate(COVER * Math.sqrt(3));
        if (!broad.contains(from) && broad.clip(from,to).isEmpty()) return Double.POSITIVE_INFINITY;
        double dx = COVER * x.length(), dy = COVER * y.length(), dz = COVER * z.length();
        var cover = new AABB(-dx,-dy,-dz,1+dx,1+dy,1+dz);
        Vec3 start = local(from);
        if (cover.contains(start)) return 0;
        Vec3 end = local(to);
        Vec3 contact = cover.clip(start,end).orElse(null);
        if (contact == null) return Double.POSITIVE_INFINITY;
        return Math.sqrt(start.distanceToSqr(contact)/start.distanceToSqr(end));
    }
}
