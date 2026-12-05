import java.io.File;
import java.util.*;
import jp.omiyalab.trainlighting.vehicle.VehicleDoorModel;
import moe.plushie.armourers_workshop.core.math.OpenVector3f;
import moe.plushie.armourers_workshop.core.skin.Skin;
import moe.plushie.armourers_workshop.core.skin.door.IntegratedDoorCatalog;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.phys.*;

class VehicleWorldCheck {
    static void run(Skin skin) {
        var catalog=IntegratedDoorCatalog.from(skin);
        var ungrouped = new VehicleDoorModel(skin,catalog,new CompoundTag());
        var independent = ungrouped.newState();
        if (ungrouped.groups.size() != ungrouped.doors.size()) throw new AssertionError("Ungrouped door ports missing");
        var first = ungrouped.groups.getFirst();
        independent.input(first.id(),true,10);
        for (var g : ungrouped.groups) {
            String door = g.doors().getFirst();
            var port = ungrouped.ports(OpenVector3f.ZERO).get(door);
            if (g.doors().size()!=1 || !VehicleDoorModel.savedGroupsAt(ungrouped.portLayout(), OpenVector3f.ZERO,port).contains(g.id())
                    || independent.closedSignal(g.id()) != (g == first ? 0 : 15))
                throw new AssertionError("Ungrouped wiring or independent closed signal: " + door);
        }
        var config=new CompoundTag();
        var group=new CompoundTag();
        var members=new net.minecraft.nbt.ListTag();
        catalog.stream().filter(d->!d.needsReview()).forEach(d->members.add(net.minecraft.nbt.StringTag.valueOf(d.id())));
        group.put("doors",members);
        group.putString("name","左侧客门");
        var groups=new CompoundTag();
        groups.put("left",group);
        config.put("groups",groups);
        var model=new VehicleDoorModel(skin,catalog,config);
        if (!"左侧客门".equals(model.groupNames.get("left"))) throw new AssertionError("channel display label");
        jp.omiyalab.trainlighting.vehicle.VehicleShadowCheck.checkPorts(model);
        jp.omiyalab.trainlighting.vehicle.VehicleShadowCheck.run(model);
        if(model.doors.size()!=2 || model.cells().isEmpty()) throw new AssertionError("Expected two resolved passenger doors");
        var compiler = new moe.plushie.armourers_workshop.core.skin.animation.runtime.SkinAnimationCompiler(
                new moe.plushie.armourers_workshop.core.skin.molang.MolangVirtualMachine());
        var clips = skin.animations().stream().map(compiler::compile).toList();
        var automatic = model.automaticClips(clips);
        if (clips.size() != 11 || automatic.size() != 9 || automatic.stream().anyMatch(a ->
                model.doors.values().stream().anyMatch(s -> a.name().equals(s.door().openClip()))))
            throw new AssertionError("door clip still registered for automatic playback");
        var rot=OpenVector3f.ZERO;
        var ports=model.ports(rot);
        if(new HashSet<>(ports.values()).size()!=2 || !model.cells().containsAll(ports.values())) throw new AssertionError("missing port");
        var state=model.newState();
        for(var spec:model.doors.values()) {
            var id=spec.door().id();
            var shut=model.leafBounds(id,0,false,rot);
            var open=model.leafBounds(id,1,false,rot);
            if(shut.isEmpty()||open.equals(shut)) throw new AssertionError("no movement: "+spec.door().name());
            var angled=model.leafCollision(id,.5,false,new OpenVector3f(0,35,0));
            if (angled.size()<2) throw new AssertionError("rotated leaf requires more than one collision part");
            var angledBox=angled.stream().reduce(AABB::minmax).orElseThrow();
            var corners=List.of(new Vec3(angledBox.minX+.01,angledBox.getCenter().y,angledBox.minZ+.01),
                    new Vec3(angledBox.maxX-.01,angledBox.getCenter().y,angledBox.minZ+.01));
            if (corners.stream().noneMatch(p->angled.stream().noneMatch(box->box.contains(p))))
                throw new AssertionError("rotated empty corners were filled");
            System.out.println("collision parts="+angled.size()+" rotated corner clear");
            boolean hit=false;
            AABB envelope=shut.stream().reduce(AABB::minmax).orElseThrow();
            for(var box:shut) {
                for (double[] delta:List.of(new double[]{3,0,0},new double[]{-3,0,0},new double[]{0,0,3},new double[]{0,0,-3})) {
                    var center=box.getCenter();
                    var direction=new Vec3(delta[0],delta[1],delta[2]);
                    var target=model.pick(state,0,rot,center.add(direction),center.subtract(direction.scale(.1)));
                    if(target!=null && target.door().equals(id)) hit=true;
                }
                if(hit) break;
            }
            if(!hit) throw new AssertionError("Cannot click real door: "+spec.door().name()+" "+envelope);
            state.manual(id,0);
            double halfway=state.progress(id,spec.ticks()/2.0);
            if(Math.abs(halfway-.5)>1e-6 || !model.ports(rot).get(id).equals(ports.get(id))) throw new AssertionError("door clock/port");
            state.manual(id,spec.ticks()/2);
            System.out.println("world door " + spec.door().name()+" port="+ports.get(id)+" meshes="+shut.size()+" closed="+envelope);
        }
        System.out.println("world door geometry OK: cells="+model.cells().size());
    }
}
