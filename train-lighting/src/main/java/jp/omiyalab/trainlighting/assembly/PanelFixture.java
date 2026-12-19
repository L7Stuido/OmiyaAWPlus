package jp.omiyalab.trainlighting.assembly;

import jp.omiyalab.trainlighting.assembly.CarLayout.*;
import com.shanhaii.dashpanels.reverser.traction.TractionSettings;
import com.shanhaii.dashpanels.reverser.content.TrainControlModule.VehicleParameters;
import net.minecraft.nbt.CompoundTag;
import java.util.Set;
import java.util.UUID;

/** DashPanels stores a module's slot and its fine transform separately. */
final class PanelFixture {
    private PanelFixture() {}

    static CompoundTag create(Part p, boolean[][] used, Set<String> names,
                              com.shanhaii.omiyadashpanels.instrument.InstrumentPack pack) {
        boolean screen=p.kind==Kind.DISPLAY;
        boolean strip=p.kind==Kind.STRIP;
        int span=strip ? 1 : (int)Math.ceil(p.width);
        int w=screen ? (int)Math.ceil(p.width) : span;
        int h=screen ? (int)Math.ceil(p.height) : span;
        int offset=screen ? 0 : (1-span)/2;
        if (p.kind==Kind.INSTRUMENT) {
            w=pack.definition().width;
            h=pack.definition().height;
            offset=0;
        }
        if (p.kind.brakeControl() || p.kind.toggle()) {
            w=p.kind.toggle() ? 1 : 3;
            h=p.kind.toggle() ? 2 : 3;
            offset=0;
        }
        if (p.kind == Kind.TRAIN_CONTROL) {
            w = 6;
            h = 4;
            offset = 0;
        }
        if (p.kind == Kind.DUAL_SOCKET) {
            w = 7;
            h = 4;
            offset = 0;
        }
        int slot=reserve(used,w,h);
        int x=slot%16-offset;
        int y=slot/16-offset;
        var tag=new CompoundTag();
        String type=screen ? "electronic_display_5x4" : p.kind==Kind.RED ? "round_red_light" : "round_white_light";
        if (p.kind==Kind.INSTRUMENT) type="instrument_"+pack.definition().template.name().toLowerCase(java.util.Locale.ROOT);
        if (!p.kind.module.isEmpty()) type=p.kind.module;
        tag.putString("type","reverser_addon:"+type);
        String label = p.kind.source.isEmpty() ? p.kind.label : p.kind.source;
        if (pack != null) label = pack.definition().name;
        if (!p.circuit.isEmpty()) {
            if (!type.equals("instrument_switch") || pack.definition().channels.stream()
                    .noneMatch(channel -> p.circuit.equals(channel.name)))
                throw new IllegalArgumentException("开关缺少输出通道 " + p.circuit);
            label = switch (p.circuit) {
                case "PANTO" -> Kind.PANTO_SWITCH.source;
                case "SG" -> Kind.ROLE.source;
                default -> Kind.PUMP.source;
            };
        }
        if (!p.name.isBlank()) label = p.name;
        if (label == null || label.isBlank()) label = p.kind.label;
        label = label.strip().replace(" - ","·").replaceAll("\\p{Cntrl}", "");
        String name = label;
        for (int n=2; !names.add(name); n++) name = label+" "+n;
        if (p.kind.doorControl() && !name.equals(p.kind.label))
            throw new IllegalArgumentException("重联需要唯一的门控名 " + p.kind.label);
        tag.putString("name",name);
        tag.putInt("pos_x",x);
        tag.putInt("pos_y",y);
        tag.putUUID("sorr_module_id",UUID.randomUUID());
        var config=child(tag,"config");
        if (p.keys != null) p.keys.forEach((action,key) ->
                child(config,"control_key_"+action).putInt("value",key));
        var position=child(config,"offset");
        // Saved offsets use the flipped panel basis. Keep the specified position
        // relative to slot (0,0) when auto-packing a different slot on the board.
        position.putDouble("x",p.dx+x/16.0);
        position.putDouble("y",p.dy);
        position.putDouble("z",p.dz+y/16.0);
        var rotation=child(config,"rotation");
        rotation.putDouble("x",p.pitch);
        rotation.putDouble("y",p.yaw);
        rotation.putDouble("z",p.roll);
        if (p.kind == Kind.DUAL_SOCKET) {
            tag.putUUID("socket_id",UUID.randomUUID());
            tag.putUUID("socket_b_id",UUID.randomUUID());
            tag.putBoolean("cover_open",true);
            tag.putBoolean("jumper_initialized",true);
            // Vec3Value only restores the vector if all three coordinates exist.
            var second = child(config,"socket_b_offset");
            second.putDouble("x",p.socketSpacing);
            second.putDouble("y",0);
            second.putDouble("z",0);
            return tag;
        }
        if (p.kind == Kind.TRAIN_CONTROL) {
            var profile = p.traction;
            var settings = profile == null ? TractionSettings.DEFAULT.withMode(TractionSettings.Mode.FULL)
                    : new TractionSettings(TractionSettings.Mode.FULL, profile.power(), profile.force(),
                        profile.brake(), profile.speed(), profile.response(), profile.adhesion(),
                        profile.acceleration(), profile.sound());
            if (!settings.valid()) throw new IllegalArgumentException("总控动力参数无效");
            tag.put("physical_traction", settings.save());
            if (p.locomotive) {
                tag.putBoolean("locomotive",true);
                tag.putString("power_type","ELECTRIC");
            }
            if (p.rear_offset != null) {
                if (!Double.isFinite(p.rear_offset) || p.rear_offset < 0) throw new IllegalArgumentException("后钩距离无效");
                tag.putDouble("rear_offset",p.rear_offset);
            }
            if (p.front_offset != null) {
                if (!Double.isFinite(p.front_offset)) throw new IllegalArgumentException("前钩距离无效");
                var parameters = VehicleParameters.DEFAULT.withModuleName(name).save();
                parameters.putDouble("front_offset",p.front_offset);
                tag.put("vehicle_parameters",parameters);
                child(config,"front_offset").putDouble("value",p.front_offset);
            }
            if (p.service_deceleration != null) {
                double rate = p.service_deceleration;
                if (!Double.isFinite(rate) || rate <= 0) throw new IllegalArgumentException("常用减速度无效");
                child(config,"service_deceleration").putDouble("value",rate);
                if (tag.contains("vehicle_parameters",10))
                    tag.getCompound("vehicle_parameters").putDouble("service_deceleration",rate);
            }
            return tag;
        }
        boolean single = p.kind==Kind.SINGLE_VALVE || type.equals("instrument_engine_valve");
        if (single || p.kind==Kind.MULTI_VALVE || type.equals("instrument_train_valve")) {
            var controller=child(tag,"controller");
            controller.putString("id","reverser_addon:"+(single ? "singlevalve" : "multivalve")+"_controller");
            controller.putInt("count",1);
            tag.putInt("position",single ? 3 : 4);
            tag.putBoolean("engaged",true);
        }
        if (p.kind==Kind.NOTCH) tag.putInt("position",8);
        if (p.kind==Kind.CUT_IN) tag.putBoolean("on",true);
        if (p.kind.brakeControl() || p.kind.toggle()) return tag;
        if (p.kind==Kind.INSTRUMENT) return tag;
        if (screen) {
            child(config,"width").putDouble("value",p.width);
            child(config,"height").putDouble("value",p.height);
            child(config,"image_urls").putString("value",p.images);
            child(config,"emissive_render").putBoolean("value",true);
        } else {
            child(config,"lamp_rectangle").putBoolean("value",strip);
            if (strip) {
                child(config,"lamp_width").putDouble("value",p.height);
                child(config,"lamp_length").putDouble("value",p.width);
            } else child(config,"diameter").putDouble("value",p.width);
            child(config,"light_color").putInt("value",p.kind==Kind.RED?14:0);
        }
        return tag;
    }

    static void bindCombinedLever(CompoundTag master, String name) {
        var config = master.getCompound("config");
        var parameters = master.contains("vehicle_parameters",10) ? master.getCompound("vehicle_parameters")
                : VehicleParameters.DEFAULT.withModuleName(master.getString("name")).save();
        for (var key : java.util.List.of("auto_throttle","auto_brake")) {
            child(config,key).putString("value",name);
            parameters.putString(key,name);
        }
        if (config.contains("service_deceleration",10))
            parameters.putDouble("service_deceleration",config.getCompound("service_deceleration").getDouble("value"));
        master.put("vehicle_parameters",parameters);
    }

    private static CompoundTag child(CompoundTag parent,String name) {
        var tag=new CompoundTag();
        parent.put(name,tag);
        return tag;
    }

    private static int reserve(boolean[][] used,int width,int height) {
        for (int y=0;y+height<=16;y++) {
            next: for (int x=0;x+width<=16;x++) {
                for (int i=x;i<x+width;i++)
                    for (int j=y;j<y+height;j++) if (used[i][j]) continue next;
                for (int i=x;i<x+width;i++)
                    for (int j=y;j<y+height;j++) used[i][j]=true;
                return x+16*y;
            }
        }
        throw new IllegalArgumentException("墙板已满，请移动部分灯具到另一格");
    }
}
