package jp.omiyalab.trainlighting.assembly;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.shanhaii.omiyadashpanels.crew.CabinPlan;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

/** Keep the native layout with the project so exporting never depends on a file path. */
final class PassengerCabin {
    static final Path DIRECTORY = CarLayout.DIRECTORY.resolve("cabins");
    private static final String CONNECTIONS = "reverser_addon:panel_connections";
    private static final Gson JSON = new Gson();

    private PassengerCabin() {}

    static JsonObject read(Path file) throws IOException {
        if (Files.size(file) > 256 * 1024) throw new IOException("乘务文件过大");
        var data = JSON.fromJson(Files.readString(file), JsonObject.class);
        if (data == null) throw new IOException("乘务文件为空");
        encode(data);
        return data;
    }

    static String encode(JsonObject data) {
        if (!data.has("floor") || data.has("marks"))
            throw new IllegalArgumentException("请选择 CabinPlan 布局文件");
        for (String field : List.of("aisle", "doors", "seats", "stands")) {
            if (!data.has(field) || !data.get(field).isJsonArray())
                throw new IllegalArgumentException("乘务布局缺少 " + field);
        }
        // Use the same record constructors and limits as CabinPlan.restore.
        var plan = JSON.fromJson(data, CabinPlan.class);
        var canonical = JSON.toJsonTree(plan).getAsJsonObject();
        if (data.has("cab") && !canonical.has("cab"))
            throw new IllegalArgumentException("请使用支持驾驶室点位的 DashPanels 附属");
        var encoded = JSON.toJson(canonical);
        if (encoded.length() > 28000) throw new IllegalArgumentException("乘务布局超过 28000 字符");
        return encoded;
    }

    static void assignSeats(CompoundTag mounts, CarLayout layout,
                            jp.omiyalab.trainlighting.vehicle.VehicleDoorModel vehicle) throws IOException {
        var occupied = new java.util.HashSet<Integer>();
        for (String key : List.of("cab","rearCab")) {
            boolean rear = key.equals("rearCab");
            if (rear && !layout.cabin.has(key)) continue;
            var cab = layout.cabin.getAsJsonObject(key);
            if (layout.cabin.has("rearCab") && !(rear ? "south" : "north").equals(cab.get("forward").getAsString()))
                throw new IOException("双端驾驶室方向应为 north、south");
            var seat = cab.getAsJsonObject("seat");
            if (seat == null) throw new IOException("缺少驾驶位 "+key+".seat");
            int index = vehicle.driverSeat(seat.get("x").getAsDouble(),seat.get("y").getAsDouble(),seat.get("z").getAsDouble());
            if (index <= 0 || !occupied.add(index)) throw new IOException("驾驶席未匹配或重复 "+key);
            mounts.putInt(rear ? "RearDriverSeat" : "DriverSeat",index);
        }
        for (String key : List.of("FiremanSeat","ConductorSeat")) {
            int index = key.equals("FiremanSeat") ? layout.firemanSeat : layout.conductorSeat;
            if (index == 0) continue;
            if (index < 1 || index > vehicle.seatCount() || !occupied.add(index))
                throw new IOException("乘务座号越界或重复 "+key);
            mounts.putInt(key,index);
        }
        if (layout.conductorSeat > 0) {
            if (layout.conductorSides < 1 || layout.conductorSides > 3) throw new IOException("车掌门侧应为 1、2 或 3");
            mounts.putInt("ConductorSides",layout.conductorSides);
        }
    }

    static void bindDriver(CompoundTag global, CarLayout layout) {
        var cab = new CompoundTag();
        cab.putUUID("id",UUID.randomUUID());
        cab.put("seat",reference(BlockPos.ZERO));
        String forward = layout.cabin.getAsJsonObject("cab").get("forward").getAsString();
        if (!List.of("north","south","west","east").contains(forward))
            throw new IllegalArgumentException("驾驶位方向无效");
        cab.putString("forward",forward);
        var targets = new ListTag();
        layout.parts.stream().filter(p -> p.kind == CarLayout.Kind.TRAIN_CONTROL
                || p.kind == CarLayout.Kind.INSTRUMENT || p.kind == CarLayout.Kind.AUTO
                || p.kind.brakeControl() || p.kind.doorControl())
                .map(CarLayout.Part::pos).distinct().forEach(pos -> {
                    var panel = reference(pos);
                    panel.putUUID("id",UUID.randomUUID());
                    targets.add(panel);
                });
        cab.put("panels",targets);
        var cabs = new ListTag();
        cabs.add(cab);
        var panels = global.getCompound(CONNECTIONS);
        panels.putInt("schema",2);
        panels.put("cabs",cabs);
        global.put(CONNECTIONS, panels);
    }

    private static CompoundTag reference(BlockPos pos) {
        var ref = new CompoundTag();
        ref.putInt("body", 0);
        ref.putLong("pos",pos.asLong());
        return ref;
    }

    static void parkJumper(CompoundTag global, BlockPos pos, CompoundTag module, double spacing) {
        var panels = global.getCompound(CONNECTIONS);
        panels.putInt("schema", 2);
        var cables = panels.getList("cables", Tag.TAG_COMPOUND);
        var cable = new CompoundTag();
        var a = reference(pos);
        var b = reference(pos);
        a.putUUID("socket", module.getUUID("socket_id"));
        b.putUUID("socket", module.getUUID("socket_b_id"));
        cable.put("a", a);
        cable.put("b", b);
        cable.putDouble("length", Math.max(1,spacing));
        cables.add(cable);
        panels.put("cables", cables);
        global.put(CONNECTIONS, panels);
    }

    static void append(CompoundTag global, JsonObject data) {
        var panels = global.getCompound(CONNECTIONS);
        panels.putInt("schema", 2);
        ListTag cabins = panels.getList("passenger_cabins", Tag.TAG_COMPOUND);
        var entry = new CompoundTag();
        entry.putInt("body", 0);
        entry.putLong("pos", BlockPos.ZERO.asLong());
        entry.putString("layout", encode(data));
        cabins.add(entry);
        panels.put("passenger_cabins", cabins);
        global.put(CONNECTIONS, panels);
    }
}
