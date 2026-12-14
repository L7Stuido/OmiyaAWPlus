package jp.omiyalab.trainlighting.vehicle;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.ryanhcode.sable.companion.math.BoundingBox3d;
import dev.ryanhcode.sable.companion.math.Pose3dc;
import dev.ryanhcode.sable.sublevel.ClientSubLevel;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.*;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Quaternionf;

import java.util.*;

/** Client door picking in model space, including blueprints without a block at every leaf. */
public final class VehicleDoorTargets {
    private static final boolean SABLE=ModList.get().isLoaded("sable");
    private static final Map<Level,Index> worlds=new IdentityHashMap<>();
    private static Target current;
    private record Target(PlacedDoors vehicle, VehicleDoorModel.Hit hit, Pose3dc pose) {}
    private static final class Index {
        final Map<Long,Set<PlacedDoors>> sections=new HashMap<>();
        final Map<PlacedDoors,Set<Long>> occupied=new IdentityHashMap<>();
        double reachBeyondAnchor;
    }

    static void add(PlacedDoors vehicle) {
        var index=worlds.computeIfAbsent(vehicle.owner.getLevel(), unused -> new Index());
        var sections=new HashSet<Long>();
        for (var cell: vehicle.interactionCells()) {
            sections.add(SectionPos.asLong(cell));
            index.reachBeyondAnchor=Math.max(index.reachBeyondAnchor,Math.sqrt(cell.distSqr(vehicle.owner.getBlockPos()))+2);
        }
        for (long section:sections) index.sections.computeIfAbsent(section,unused->new HashSet<>()).add(vehicle);
        index.occupied.put(vehicle,sections);
    }

    static void remove(PlacedDoors vehicle) {
        if (current!=null && current.vehicle==vehicle) current=null;
        var level=vehicle.owner.getLevel();
        var index=worlds.get(level);
        if (index==null) return;
        var occupied=index.occupied.remove(vehicle);
        if (occupied!=null) for (long key:occupied) {
            var set=index.sections.get(key);
            set.remove(vehicle);
            if (set.isEmpty()) index.sections.remove(key);
        }
        if (index.occupied.isEmpty()) worlds.remove(level);
    }

    public static void update(Minecraft mc,float partial) {
        current=null;
        var player=mc.player;
        var index=worlds.get(mc.level);
        if (index==null || player==null || player.isSpectator() || mc.getCameraEntity()!=player) return;
        var eye=SABLE ? dev.ryanhcode.sable.Sable.HELPER.getEyePositionInterpolated(player,partial) : player.getEyePosition(partial);
        double range=player.blockInteractionRange();
        var end=eye.add(player.getViewVector(partial).scale(range));
        if (mc.hitResult instanceof EntityHitResult entity && eye.distanceTo(entity.getLocation())<range)
            end=entity.getLocation();
        double now=VehicleDoorSync.animationTick(mc.level)+(double)partial;
        trace(mc,index,eye,end,now,null);
        if (SABLE) {
            var bounds=new BoundingBox3d(new AABB(eye,end).inflate(index.reachBeyondAnchor));
            for (var sub:dev.ryanhcode.sable.Sable.HELPER.getAllIntersecting(mc.level,bounds))
                if (sub instanceof ClientSubLevel body) trace(mc,index,eye,end,now,body.renderPose(partial));
        }
    }

    private static void trace(Minecraft mc, Index index, Vec3 eye, Vec3 end, double now, Pose3dc pose) {
        var from=pose==null ? eye : pose.transformPositionInverse(eye);
        var to=pose==null ? end : pose.transformPositionInverse(end);
        // At normal reach the ray normally crosses just one section.
        var min=SectionPos.of(BlockPos.containing(from));
        var max=SectionPos.of(BlockPos.containing(to));
        Set<PlacedDoors> checked=min.equals(max) ? null : new HashSet<>();
        for (int x=Math.min(min.x(),max.x());x<=Math.max(min.x(),max.x());x++)
            for (int y=Math.min(min.y(),max.y());y<=Math.max(min.y(),max.y());y++)
                for (int z=Math.min(min.z(),max.z());z<=Math.max(min.z(),max.z());z++) {
                    var cars=index.sections.get(SectionPos.asLong(x,y,z));
                    if (cars==null) continue;
                    for (var car:cars) {
                        if (car.owner.isRemoved() || checked!=null && !checked.add(car)) continue;
                        var hit=car.pickLocal(from,to,now);
                        if (hit!=null && (current==null || hit.t()<current.hit.t()) && car.visible(mc.player,eye,end,hit.t()))
                            current=new Target(car,hit,pose);
                    }
                }
    }

    static PlacedDoors vehicle() { return current==null ? null : current.vehicle; }
    static VehicleDoorModel.Hit hit(PlacedDoors vehicle) {
        return current!=null && current.vehicle==vehicle ? current.hit : null;
    }

    // A missing placeholder has no vanilla block highlight event of its own.
    public static void render(RenderLevelStageEvent event) {
        if (event.getStage()!=RenderLevelStageEvent.Stage.AFTER_BLOCK_ENTITIES || current==null) return;
        var mc=Minecraft.getInstance();
        if (mc.options.hideGui || mc.player==null || mc.player.isSpectator()) return;
        if (mc.hitResult instanceof BlockHitResult block && block.getType()==HitResult.Type.BLOCK
                && PlacedDoors.at(mc.level,block.getBlockPos())==current.vehicle) return;
        var poses=event.getPoseStack();
        var origin=current.vehicle.owner.getBlockPos().getCenter();
        var pose=current.pose;
        var offset=(pose==null ? origin : pose.transformPosition(origin)).subtract(event.getCamera().getPosition());
        poses.pushPose();
        poses.translate(offset.x,offset.y,offset.z);
        if (pose!=null) {
            poses.mulPose(new Quaternionf(pose.orientation()));
            poses.scale((float)pose.scale().x(),(float)pose.scale().y(),(float)pose.scale().z());
        }
        var buffers=mc.renderBuffers().bufferSource();
        LevelRenderer.renderLineBox(poses,buffers.getBuffer(RenderType.lines()),current.hit.bounds(),0,0,0,.85f);
        poses.popPose();
        buffers.endBatch(RenderType.lines());
    }
}
