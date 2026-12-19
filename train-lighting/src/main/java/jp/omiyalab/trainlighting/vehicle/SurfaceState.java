package jp.omiyalab.trainlighting.vehicle;

import dev.ryanhcode.sable.Sable;
import java.util.*;
import moe.plushie.armourers_workshop.core.blockentity.SkinnableBlockEntity;
import moe.plushie.armourers_workshop.core.math.*;
import moe.plushie.armourers_workshop.core.skin.Skin;
import moe.plushie.armourers_workshop.core.skin.SkinLoader;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.*;
import net.neoforged.fml.ModList;

public final class SurfaceState {
    public interface Holder { SurfaceState omiya$surface(); }
    public static final boolean SABLE=ModList.get().isLoaded("sable");
    public static final String KEY="OmiyaSurface";
    public static final int LIMIT=8192;
    static final Set<SkinnableBlockEntity> CLIENT=Collections.newSetFromMap(new WeakHashMap<>());
    final SkinnableBlockEntity owner;
    final List<Stroke> strokes=new ArrayList<>();
    final SurfaceWeather weather=new SurfaceWeather();
    int generation;
    private String identifier="";
    private SurfaceGeometry geometry;
    private long retry;
    private double radius;
    public SurfaceState(SkinnableBlockEntity owner) { this.owner=owner; }

    public void tick() {
        var level=owner.getLevel();
        if (level==null || !owner.isParent()) return;
        if (level.isClientSide) CLIENT.add(owner);
        if (!identifier.equals(owner.getSkin().identifier())) {
            identifier=owner.getSkin().identifier();
            geometry=null;
            retry=0;
            radius=2;
            for (var ref:owner.getRefers()) radius=Math.max(radius,Math.sqrt(ref.distSqr(BlockPos.ZERO))+2);
            weather.bounds(this);
            generation++;
        }
        if (level instanceof net.minecraft.server.level.ServerLevel server) weather.tick(this,server);
    }

    public static SurfaceState of(SkinnableBlockEntity owner) {
        return ((Holder)owner).omiya$surface();
    }

    void releaseGeometry() { geometry=null; }

    SurfaceGeometry geometry() {
        if (geometry!=null) return geometry;
        long tick=owner.getLevel().getGameTime();
        if (tick<retry || identifier.isEmpty()) return null;
        var loader=SkinLoader.getInstance();
        Skin skin=loader.getSkin(identifier);
        if (skin==null) {
            retry=tick+20;
            loader.loadSkin(identifier,null);
            return null;
        }
        geometry=SurfaceGeometry.get(skin);
        return geometry;
    }

    Vec3 anchor() { return owner.getBlockPos().getCenter(); }
    Vec3 world(Vec3 p) {
        if (!SABLE) return p;
        var body=Sable.HELPER.getContaining(owner.getLevel(),owner.getBlockPos());
        return body==null ? p : body.logicalPose().transformPosition(p);
    }
    Vec3 storage(Vec3 p) {
        if (!SABLE) return p;
        var body=Sable.HELPER.getContaining(owner.getLevel(),owner.getBlockPos());
        return body==null ? p : body.logicalPose().transformPositionInverse(p);
    }
    boolean nearby(Vec3 eye,double distance) {
        return world(anchor()).distanceToSqr(eye)<=Math.pow(radius+distance,2);
    }
    OpenMatrix4f rotation() {
        var angles=SkinnableBlockEntity.getRotations(owner.getBlockState());
        return new OpenMatrix4f(new OpenQuaternionf(angles.x(),angles.y(),angles.z(),true));
    }
    PlacedDoors car() { return ((PlacedDoors.Holder)owner).omiya$doors(); }

    record Hit(SurfaceState state,SurfaceGeometry.Face face,Vec3 point,Vec3 contact,double t) {}
    Hit pick(Player player,Vec3 eye,Vec3 end,double now) {
        if (owner.isRemoved() || owner.getLevel()!=player.level() || !nearby(eye,player.blockInteractionRange())) return null;
        var model=geometry();
        if (model==null) return null;
        var inverse=rotation();
        inverse.invert();
        Vec3 a=SurfaceGeometry.apply(inverse,storage(eye).subtract(anchor()));
        Vec3 b=SurfaceGeometry.apply(inverse,storage(end).subtract(anchor()));
        var result=new Hit[1];
        var car=car();
        for (var region:model.regions) {
            if (region.root==null) continue;
            var pose=region.motion(car,now);
            if (pose!=null) pose.invert();
            Vec3 from=SurfaceGeometry.apply(pose,a);
            Vec3 to=SurfaceGeometry.apply(pose,b);
            Vec3 delta=to.subtract(from);
            region.root.visit(new AABB(from,to).inflate(.00001),face -> {
                double t=face.distance(from,delta);
                if (t<=1 && (result[0]==null || result[0].t>t))
                    result[0]=new Hit(this,face,from.lerp(to,t),eye.lerp(end,t),t);
            });
        }
        var hit=result[0];
        if (hit==null) return null;
        var previous=PlacedDoors.IGNORED_OUTLINE.get();
        PlacedDoors.IGNORED_OUTLINE.set(owner);
        try {
            var clip=new ClipContext(eye,eye.lerp(end,Math.max(0,hit.t-1e-5)),
                    ClipContext.Block.OUTLINE,ClipContext.Fluid.NONE,player);
            return player.level().clip(clip).getType()==HitResult.Type.MISS ? hit : null;
        } finally {
            if (previous==null) PlacedDoors.IGNORED_OUTLINE.remove(); else PlacedDoors.IGNORED_OUTLINE.set(previous);
        }
    }

    record Stroke(int face,Vec3 from,Vec3 to,int color,int width) {
        static final int SIZE=9;
        static Vec3 read(int[] data,int i) {
            return new Vec3(data[i]/4096.,data[i+1]/4096.,data[i+2]/4096.);
        }
        static void write(int[] data,int i,Vec3 p) {
            data[i]=(int)Math.round(p.x*4096);
            data[i+1]=(int)Math.round(p.y*4096);
            data[i+2]=(int)Math.round(p.z*4096);
        }
        void put(int[] data,int i) {
            data[i]=face;
            write(data,i+1,from);
            write(data,i+4,to);
            data[i+7]=color;
            data[i+8]=width;
        }
        static Stroke get(int[] data,int i) {
            return new Stroke(data[i],read(data,i+1),read(data,i+4),data[i+7],data[i+8]);
        }
    }

    void clear() { strokes.clear(); generation++; }

    public CompoundTag save() {
        var tag=new CompoundTag();
        if (weather.any()) tag.putIntArray("Weather",weather.amounts.clone());
        if (!strokes.isEmpty()) {
            int[] data=new int[strokes.size()*Stroke.SIZE];
            int offset=0;
            for (var stroke:strokes) {
                stroke.put(data,offset);
                offset+=Stroke.SIZE;
            }
            tag.putIntArray("Chalk",data);
        }
        return tag;
    }
    public void load(CompoundTag tag) {
        weather.load(tag==null?new int[0]:tag.getIntArray("Weather"));
        int[] data=tag==null?new int[0]:tag.getIntArray("Chalk");
        if (data.length==strokes.size()*Stroke.SIZE) {
            int i=0;
            while (i<data.length && strokes.get(i/Stroke.SIZE).equals(Stroke.get(data,i))) i+=Stroke.SIZE;
            if (i==data.length) return;
        }
        clear();
        for (int i=0;i+Stroke.SIZE<=data.length && strokes.size()<LIMIT;i+=Stroke.SIZE) {
            var stroke=Stroke.get(data,i);
            if (Math.abs((long)stroke.width)<=200 && stroke.from.distanceToSqr(stroke.to)<2) strokes.add(stroke);
        }
    }
}
