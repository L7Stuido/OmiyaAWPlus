package jp.omiyalab.trainlighting.vehicle;

import com.mojang.blaze3d.vertex.PoseStack;
import jp.omiyalab.trainlighting.compat.WorkshopGlowInput;
import moe.plushie.armourers_workshop.core.block.SkinnableBlock;
import java.lang.ref.WeakReference;
import java.util.*;
import moe.plushie.armourers_workshop.builder.client.gui.advancedbuilder.panel.BuilderDoorPanel;
import moe.plushie.armourers_workshop.core.blockentity.SkinnableBlockEntity;
import moe.plushie.armourers_workshop.core.client.animation.AnimationManager;
import moe.plushie.armourers_workshop.core.client.bake.BakedSkin;
import moe.plushie.armourers_workshop.core.client.bake.BakedSkinPart;
import moe.plushie.armourers_workshop.core.math.OpenTransform3f;
import moe.plushie.armourers_workshop.core.skin.animation.core.SkinAnimationTransform;
import moe.plushie.armourers_workshop.core.skin.animation.core.SkinAnimationPose;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.BlockPos;
import net.neoforged.neoforge.client.event.RenderHighlightEvent;
import net.neoforged.neoforge.network.PacketDistributor;

public final class VehicleDoorClient {
    private record Bone(String name,SkinAnimationTransform transform,OpenTransform3f base,
                        SkinAnimationPose closed,SkinAnimationPose open) {}
    private record DoorBones(VehicleDoorModel.Spec spec, Bone[] bones) {}
    private static final Map<AnimationManager,WeakReference<PlacedDoors>> OWNERS=new WeakHashMap<>();
    private static final Map<BakedSkin,Map<VehicleDoorModel,DoorBones[]>> BONES=new WeakHashMap<>();
    private VehicleDoorClient() {}

    public static void bind(AnimationManager manager,SkinnableBlockEntity owner) {
        if(manager==null || manager==AnimationManager.NONE || !(owner instanceof PlacedDoors.Holder holder)) return;
        var vehicle=holder.omiya$doors();
        if(vehicle==null || vehicle.model.doors.isEmpty()) {OWNERS.remove(manager);return;}
        var ref=OWNERS.get(manager);
        if(ref==null || ref.get()!=vehicle) OWNERS.put(manager,new WeakReference<>(vehicle));
    }

    public static void apply(AnimationManager manager,BakedSkin skin,float partial) {
        var ref=OWNERS.get(manager);
        var vehicle=ref==null?null:ref.get();
        if(vehicle==null || vehicle.owner.getLevel()==null) return;
        // The baker and the placed block can hold separate decodes of the same database asset.
        if(vehicle.skin!=skin.skin() && !skin.identifier().equals(vehicle.databaseSkinId)) return;
        var model=vehicle.model;
        var perSkin=BONES.computeIfAbsent(skin,ignored->new WeakHashMap<>());
        var groups=perSkin.get(model);
        if(groups==null) {
            var grouped=new LinkedHashMap<VehicleDoorModel.Spec,List<Bone>>();
            collect(skin.parts(),model,grouped);
            groups=grouped.entrySet().stream().map(e->new DoorBones(e.getKey(),e.getValue().toArray(Bone[]::new)))
                    .toArray(DoorBones[]::new);
            perSkin.put(model,groups);
        }
        double now=VehicleDoorSync.animationTick(vehicle.owner.getLevel())+(double)partial;
        for(var group:groups) {
            var spec=group.spec;
            String id=spec.door().id();
            boolean closing=vehicle.state.closing(id);
            double progress=vehicle.state.progress(id,now);
            boolean endpoint=!closing && (progress==0 || progress==1);
            String clip=endpoint ? null : model.clip(spec,closing);
            double position=endpoint ? 0 : model.clipPosition(spec,closing,progress);
            // The baked skin may be shared across cars. Always restore its transforms.
            for(var bone:group.bones) {
                var sample=endpoint ? (progress==0 ? bone.closed : bone.open)
                        : model.pose(clip,bone.name,bone.base,position);
                if(sample!=null) bone.transform.set(sample);
            }
        }
    }

    private static void collect(List<BakedSkinPart> parts,VehicleDoorModel model,Map<VehicleDoorModel.Spec,List<Bone>> bones) {
        for(var part:parts) {
            var id=part.part().properties().get("omiya:blockbench_node");
            if(id!=null && part.part().transform() instanceof OpenTransform3f base) {
                for(var spec:model.doors.values()) if(spec.roles().containsKey(id)) {
                    var transform=SkinAnimationTransform.of(part.transform());
                    if(transform!=null) bones.computeIfAbsent(spec, ignored->new ArrayList<>()).add(new Bone(part.name(),transform,base,
                            model.pose(spec.door().openClip(),part.name(),base,0),
                            model.pose(spec.door().openClip(),part.name(),base,1)));
                }
            }
            collect(part.children(),model,bones);
        }
    }

    static void edit(PlacedDoors vehicle,BlockPos port,String door) {
        var expected=vehicle.owner.getSkin().identifier();
        BuilderDoorPanel.openPlaced(vehicle.skin,vehicle.config,door,port,config->VehicleDoorEdit.send(port,expected,config));
    }

    public static void use(net.neoforged.neoforge.client.event.InputEvent.InteractionKeyMappingTriggered event) {
        var mc = Minecraft.getInstance();
        if (!event.isUseItem() || event.getHand()!=net.minecraft.world.InteractionHand.MAIN_HAND || mc.screen!=null
                || mc.player==null || mc.player.isSpectator()) return;
        if (VehicleDoorEdit.wrench(mc.player)) {
            if (VehicleDoorTargets.routeEditor()) return;
            VehicleDoorTargets.update(mc,1.0f);
            var vehicle=VehicleDoorTargets.vehicle();
            var door=vehicle==null?null:VehicleDoorTargets.hit(vehicle);
            if (door!=null && !door.isSeat() && mc.player.mayBuild()) {
                var port=net.minecraft.core.BlockPos.containing(vehicle.owner.getBlockPos().getCenter().add(door.bounds().getCenter()));
                if (PlacedDoors.at(mc.level,port)!=vehicle) port=vehicle.owner.getBlockPos();
                if (mc.level.mayInteract(mc.player,port)) {
                    edit(vehicle,port,door.door());
                    event.setSwingHand(true);
                    event.setCanceled(true);
                }
            }
            return;
        }
        if (mc.player.getMainHandItem().isEmpty()) {
            if (WorkshopGlowInput.matches(mc.player, event.getHand())
                    && mc.hitResult instanceof net.minecraft.world.phys.BlockHitResult block
                    && block.getType() == net.minecraft.world.phys.HitResult.Type.BLOCK
                    && mc.level.getBlockState(block.getBlockPos()).getBlock() instanceof SkinnableBlock
                    && net.neoforged.fml.ModList.get().isLoaded("axiom")) return;
            VehicleDoorTargets.update(mc,1.0f);
            var target=VehicleDoorTargets.vehicle();
            if (target!=null) {
                var hit=VehicleDoorTargets.hit(target);
                if (hit!=null && hit.isSeat() && (mc.player.isSecondaryUseActive() || mc.player.isPassenger())) return;
                PacketDistributor.sendToServer(new VehicleDoorEdit.Manual(target.owner.getBlockPos()));
                event.setSwingHand(true);
                event.setCanceled(true);
                return;
            }
        }
        if (!(mc.hitResult instanceof net.minecraft.world.phys.BlockHitResult hit)
                || hit.getType()!=net.minecraft.world.phys.HitResult.Type.BLOCK) return;
        var item = net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(mc.player.getMainHandItem().getItem());
        boolean cable = item.getNamespace().equals("drivebysable") && (item.getPath().equals("cable") || item.getPath().equals("cable_cutter"));
        if (cable ? jp.omiyalab.trainlighting.compat.VehicleDoorWiring.use(mc.player,hit,item.getPath().equals("cable_cutter"))
                : VehicleDoorEdit.useTarget(mc.player,hit.getBlockPos())) {
            event.setSwingHand(true);
            event.setCanceled(true);
        }
    }

    public static void highlight(RenderHighlightEvent.Block event) {
        var client=Minecraft.getInstance();
        if(client.level==null || client.player==null) return;
        var pos=event.getTarget().getBlockPos();
        var vehicle=PlacedDoors.at(client.level,pos);
        var block=client.level.getBlockEntity(pos);
        var pointed=VehicleDoorTargets.vehicle();
        if(vehicle==null) {
            // Non-door AW cells keep vanilla block highlighting. A missing
            // placeholder is handled by VehicleDoorTargets.render instead.
            return;
        }
        if (pointed==null && VehicleDoorEdit.wrench(client.player) && block!=vehicle.owner) return;
        if(pointed!=null && pointed!=vehicle) { event.setCanceled(true); return; }
        var hit=VehicleDoorTargets.hit(vehicle);
        var item=net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(client.player.getMainHandItem().getItem());
        boolean wiring=item.getNamespace().equals("drivebysable") && (item.getPath().equals("cable") || item.getPath().equals("cable_cutter"));
        var anchor=wiring ? vehicle.pickPort(pos,client.player) : null;
        if (!vehicle.doorCell(pos) && hit==null && anchor==null) return;
        event.setCanceled(true);
        PoseStack poses=event.getPoseStack();
        var camera=event.getCamera().getPosition();
        if (!(block instanceof SkinnableBlockEntity) && anchor==null) {
            var resident=vehicle.residentOutline(pos,client.player,hit);
            if (!resident.isEmpty()) {
                jp.omiyalab.trainlighting.mixin.VehicleBlockOutline.draw(poses,event.getMultiBufferSource().getBuffer(RenderType.lines()),
                        resident,pos.getX()-camera.x,pos.getY()-camera.y,pos.getZ()-camera.z,0,0,0,.4f);
                return;
            }
        }
        if(hit==null && anchor==null) {
            if (block == vehicle.owner) {
                jp.omiyalab.trainlighting.mixin.VehicleBlockOutline.draw(poses,event.getMultiBufferSource().getBuffer(RenderType.lines()),
                        net.minecraft.world.phys.shapes.Shapes.block(),pos.getX()-camera.x,pos.getY()-camera.y,pos.getZ()-camera.z,0,0,0,.4f);
            }
            return;
        }
        var box=anchor!=null ? anchor.box() : hit.bounds().move(vehicle.owner.getBlockPos().getCenter());
        // Sable transforms the highlight pose for a storage-space hit, like vanilla block outlines.
        LevelRenderer.renderLineBox(poses,event.getMultiBufferSource().getBuffer(RenderType.lines()),
                box.move(-camera.x,-camera.y,-camera.z),0,0,0,.85f);
    }
}
