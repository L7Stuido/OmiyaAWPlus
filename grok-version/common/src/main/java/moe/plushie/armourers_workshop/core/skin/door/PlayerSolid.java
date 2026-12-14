package moe.plushie.armourers_workshop.core.skin.door;

import moe.plushie.armourers_workshop.core.math.OpenMatrix4f;
import moe.plushie.armourers_workshop.core.math.OpenVector3f;
import moe.plushie.armourers_workshop.core.skin.part.SkinPart;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

/** A BB cube stores one corner and its three adjacent corners. Mesh faces store triangles. */
public record PlayerSolid(Vec3 a, Vec3 b, Vec3 c, Vec3 d) {
    public static final String KEY = "omiya:player_solids";
    public static final String SEAT_KEY = "omiya:seat_cubes";

    public static boolean present(List<SkinPart> parts) {
        return present(parts,KEY);
    }

    public static boolean present(List<SkinPart> parts,String key) {
        for (var part : parts)
            if (part.properties().containsKey(key) || present(part.children(),key)) return true;
        return false;
    }

    public static List<PlayerSolid> read(SkinPart part) {
        return read(part,KEY);
    }

    public static List<PlayerSolid> read(SkinPart part,String key) {
        if (!(part.properties().get(key) instanceof List<?> values)) return List.of();
        var solids = new ArrayList<PlayerSolid>();
        for (Object value : values) {
            if (!(value instanceof List<?> row) || (row.size()!=9 && row.size()!=12)) continue;
            if (!row.stream().allMatch(n -> n instanceof Number x && Double.isFinite(x.doubleValue()))) continue;
            solids.add(new PlayerSolid(point(row,0),point(row,3),point(row,6),row.size()==12 ? point(row,9) : null));
        }
        return solids;
    }

    private static Vec3 point(List<?> row,int i) {
        return new Vec3(((Number)row.get(i)).doubleValue(),((Number)row.get(i+1)).doubleValue(),((Number)row.get(i+2)).doubleValue());
    }

    public List<Float> encode() {
        var values=new ArrayList<Float>();
        for (var p : d==null ? List.of(a,b,c) : List.of(a,b,c,d)) {
            values.add((float)p.x); values.add((float)p.y); values.add((float)p.z);
        }
        return values;
    }

    private static Vec3 transform(OpenMatrix4f matrix,Vec3 point) {
        var v=new OpenVector3f((float)point.x,(float)point.y,(float)point.z).transforming(matrix);
        return new Vec3(v.x(),v.y(),v.z());
    }

    public PlayerSolid transform(OpenMatrix4f matrix) {
        return new PlayerSolid(transform(matrix,a),transform(matrix,b),transform(matrix,c),d==null ? null : transform(matrix,d));
    }

    public Vec3[] corners() {
        if (d==null) return new Vec3[]{a,b,c};
        Vec3 u=b.subtract(a), v=c.subtract(a);
        return new Vec3[]{a,b,c,c.add(u),d,d.add(u),d.add(v),d.add(u).add(v)};
    }

    public AABB bounds() {
        AABB bounds=new AABB(a,a);
        for (Vec3 p:corners()) bounds=bounds.minmax(new AABB(p,p));
        return bounds;
    }
}
