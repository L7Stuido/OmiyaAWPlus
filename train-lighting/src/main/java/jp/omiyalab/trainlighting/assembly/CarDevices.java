package jp.omiyalab.trainlighting.assembly;

import com.crystaelix.simurail.addon.CouplerEquipment;
import com.crystaelix.simurail.addon.PantographAppearance;
import com.crystaelix.simurail.addon.PantographModelTransform;
import com.crystaelix.simurail.addon.compat.BlueprintLinkNbt;
import com.shanhaii.omiyadashpanels.pantograph.PantographOffsets;
import com.shanhaii.omiyadashpanels.instrument.InstrumentPack;
import com.shanhaii.omiyadashpanels.instrument.InstrumentState;
import jp.omiyalab.trainlighting.assembly.CarLayout.*;
import net.minecraft.client.Minecraft;
import net.minecraft.core.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.*;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;

import java.util.*;

final class CarDevices {
    private final CarBlueprint car;
    final Map<String,InstrumentPack> instruments = new LinkedHashMap<>();
    private final Set<String> names = new HashSet<>();
    CarDevices(CarBlueprint car) { this.car=car; }

    void install(CarLayout layout) throws java.io.IOException {
        var parts = layout.parts;
        List<Part> bogeys=parts.stream().filter(p->p.kind==Kind.BOGEY)
                .sorted(Comparator.comparingInt(p -> p.z)).toList();
        if (bogeys.isEmpty()) throw new IllegalArgumentException("请添加转向架");
        var panels=new LinkedHashMap<BlockPos,List<Part>>();
        for (Part part:parts) {
            if (part.kind==Kind.INSTRUMENT && !instruments.containsKey(part.instrument))
                instruments.put(part.instrument,CabInstruments.read(layout.projectRoot,part.instrument));
            switch(part.kind) {
                case BOGEY -> bogey(part,bogeys);
                case COUPLER -> coupler(part,bogeys);
                case PANTOGRAPH -> pantograph(part);
                default -> panels.computeIfAbsent(part.pos(),ignored->new ArrayList<>()).add(part);
            }
        }
        panels.forEach((pos, fixtures) -> panel(pos, fixtures, layout));
        if (layout.brake == Brake.STEPPED) car.connectCombinedLever();
    }

    static BlockState state(String id, Direction facing) {
        return BuiltInRegistries.BLOCK.getOptional(ResourceLocation.parse(id))
                .orElseThrow(()->new IllegalArgumentException("缺失 "+id))
                .defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING,facing);
    }

    static CompoundTag defaults(BlockState state,BlockPos pos) {
        var be=((EntityBlock)state.getBlock()).newBlockEntity(pos,state);
        if (be==null) throw new IllegalStateException("方块实体创建失败");
        return be.saveWithFullMetadata(Minecraft.getInstance().level.registryAccess());
    }

    private static int pixels(double value) {return (int)Math.round(value*16);}
    private static int angle(double value) {return (int)Math.round(value);}

    private static CompoundTag links(Part part, CompoundTag tag, BlueprintLinkNbt.Kind kind) {
        return BlueprintLinkNbt.save(kind,tag,part.pos(),pos -> new BlueprintLinkNbt.Ref(0,pos));
    }

    private void bogey(Part p, List<Part> sorted) {
        var state=state("simurail:physics_bogey",p.facing());
        var data=defaults(state,p.pos());
        var options=data.getCompound("options");
        options.putFloat("axle_offset",(float)p.axleOffset);
        if (p.verticalOnly) options.putShort("flags",(short)((options.getShort("flags") | 8) & ~16));
        if (p.suspensionStrength!=null) data.putInt("simurail_vertical_suspension_strength",p.suspensionStrength);
        if (p.pitchMM!=null) data.putInt("OmiyaPitchMM",p.pitchMM);
        var type=options.getCompound("type");
        if (!p.model.isBlank()) {
            var extra=new CompoundTag();
            extra.putString("bbmodel_id",p.model);
            if (p.extra != null) {
                for (String key : List.of("bbmodel_wheel_diameter","bbmodel_small_diameter")) {
                    if (!p.extra.has(key)) continue;
                    double diameter = p.extra.get(key).getAsDouble();
                    if (!(diameter>=1 && diameter<=128)) throw new IllegalArgumentException("轮径限 1–128 BB");
                    extra.putDouble(key,diameter);
                }
            }
            if (!p.steamAxle.isEmpty()) {
                if (!Set.of("driver","idler").contains(p.steamAxle))
                    throw new IllegalArgumentException("无效蒸汽走行架类型");
                extra.putString("bbmodel_steam",p.steamAxle);
            }
            extra.putInt("free_axle_count",p.axles);
            extra.putInt("free_axle_spacing",p.spacing);
            extra.putInt("free_animated",1);
            extra.putInt("free_hide_base",1);
            extra.putInt("free_show_axles",0);
            extra.putString("bbmodel_anim",p.animation);
            extra.putInt("bbmodel_wheel_rev",p.revolutions);
            extra.putInt("bbmodel_rate",p.animationRate);
            extra.putInt("bbmodel_invert",p.invert?1:0);
            extra.putInt("bbmodel_x",pixels(p.dx));
            extra.putInt("bbmodel_y",pixels(p.dy));
            extra.putInt("bbmodel_z",pixels(p.dz));
            extra.putInt("bbmodel_rx",angle(p.pitch));
            extra.putInt("bbmodel_ry",angle(p.yaw));
            extra.putInt("bbmodel_rz",angle(p.roll));
            type.put("extra",extra);
        }
        if (p.audio != null) data.merge(p.audio.settings());
        int index=sorted.indexOf(p);
        for (int delta:new int[]{-1,1}) {
            if (index+delta<0 || index+delta>=sorted.size()) continue;
            var other=sorted.get(index+delta);
            String key="connection_"+(p.reverse==(delta>0)?"front":"back");
            data.put(key,NbtUtils.writeBlockPos(other.pos()));
            data.putBoolean(key+"_front",other.reverse==(delta<0));
        }
        car.add(p.pos(),state,links(p,data,BlueprintLinkNbt.Kind.BOGEY));
    }

    private void coupler(Part p,List<Part> sorted) {
        var state=state("simurail:automatic_coupler",p.facing());
        var data=defaults(state,p.pos());
        var near=sorted.stream().min(Comparator.comparingDouble(b->p.pos().distSqr(b.pos()))).orElseThrow();
        data.put("connected_offset",NbtUtils.writeBlockPos(near.pos().subtract(p.pos())));
        data.putBoolean("connected_front",near.reverse==(p.z>near.z));
        data.putString("type","simurail:"+p.hook);
        if ("knuckle".equals(p.hook)) data.putBoolean("OmiyaTongueOpen",true);
        data.putDouble("simurail_brake_weakener_coupler_offset_x",p.dx);
        data.putDouble("simurail_brake_weakener_coupler_offset_y",p.dy);
        data.putDouble("simurail_brake_weakener_coupler_offset_z",p.dz);
        new CouplerEquipment(p.model,p.animation,0,0,0,p.electric).write(data);
        if (p.buffer!=null) {
            var buffer=new CompoundTag();
            buffer.putInt("travel",p.buffer.travel());
            buffer.putInt("frequency",p.buffer.frequency());
            buffer.putInt("damping",p.buffer.damping());
            data.put("OmiyaBuffer",buffer);
        }
        car.add(p.pos(),state,links(p,data,BlueprintLinkNbt.Kind.COUPLER));
    }

    private void pantograph(Part p) {
        var state=state("electroenergetics:pantograph",p.facing())
                .setValue(PantographAppearance.CUSTOM,!p.model.isBlank());
        var data=defaults(state,p.pos());
        data.putString(PantographAppearance.MODEL_TAG,p.model);
        PantographOffsets.write(data,PantographOffsets.toFrame(new Vec3(p.dx,p.dy,p.dz),p.facing()));
        new PantographModelTransform(PantographModelTransform.IDENTITY.offset(),
                new PantographModelTransform.Axes(angle(p.pitch),angle(p.yaw),angle(p.roll))).write(data);
        car.add(p.pos(),state,data);
    }

    private static void parameters(CompoundTag tag,com.google.gson.JsonObject values) {
        if (values == null) return;
        for (var entry : values.entrySet()) {
            var key = entry.getKey();
            var element = entry.getValue();
            if (!key.matches("[a-z_0-9]{1,48}") || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isNumber()
                    || !Double.isFinite(element.getAsDouble()) || element.getAsDouble()<0)
                throw new IllegalArgumentException("蒸汽参数无效 "+key);
            tag.putDouble(key,element.getAsDouble());
        }
    }

    private void panel(BlockPos pos,List<Part> fixtures,CarLayout layout) {
        var facing=fixtures.getFirst().facing();
        var state=state("dashpanels:wall_control_panel",facing);
        var data=defaults(state,pos);
        if (layout.transparentPanels) data.putString("skin", "reverser_addon:gunmu_wall");
        var modules=new ListTag();
        var items=new ListTag();
        var slots=new boolean[16][16];
        for (var part:fixtures) {
            if (part.facing()!=facing) throw new IllegalArgumentException("同一墙板需同向 "+pos.toShortString());
            var pack=instruments.get(part.instrument);
            var module=PanelFixture.create(part,slots,names,pack);
            if (part.kind == Kind.DUAL_SOCKET && layout.carPhysics != null)
                module.put("sorr_car", layout.carPhysics.save());
            if (part.kind == Kind.DUAL_SOCKET && part.tenderSupply) {
                var supply = new CompoundTag();
                supply.putDouble("coal_kg",12000);
                supply.putDouble("water_kg",17000);
                parameters(supply,layout.steam_tender);
                module.put("steam_tender",supply);
            }
            if (part.kind == Kind.TRAIN_CONTROL && layout.brake == Brake.STEAM) {
                module.putString("power_type","STEAM");
                if (layout.firemanSeat > 0) module.putInt("fireman_seat",layout.firemanSeat);
                var steam = new CompoundTag();
                steam.putDouble("pressure_kpa",1400);
                steam.putDouble("water_level",.68);
                steam.putDouble("fire_kg",260);
                steam.putDouble("coal_kg",0);
                steam.putDouble("water_kg",0);
                parameters(steam,layout.steam);
                module.put("steam",steam);
            }
            car.registerModule(part,module,layout.brake == Brake.STEPPED && CabInstruments.combined(pack));
            modules.add(module);
            if (part.kind==Kind.INSTRUMENT) {
                var instrument=new InstrumentState();
                instrument.bind(pack);
                instrument.save(module);
                items.add(instrument.item().save(Minecraft.getInstance().level.registryAccess()));
                continue;
            }
            var item=new CompoundTag();
            item.putString("id",module.getString("type"));
            item.putInt("count",1);
            items.add(item);
        }
        data.putString("network",UUID.randomUUID().toString());
        data.put("modules",modules);
        data.put("container",items);
        car.add(pos,state,data);
        // Gunwood hides the entire block, including its modules.
        if (fixtures.stream().allMatch(p -> p.hideRelay && p.kind.toggle())) car.paint(pos);
    }
}
