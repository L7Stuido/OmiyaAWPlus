package jp.omiyalab.trainlighting.assembly;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import moe.plushie.armourers_workshop.core.skin.Skin;
import moe.plushie.armourers_workshop.core.skin.door.IntegratedDoorCatalog;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.neoforged.fml.loading.FMLPaths;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** A car's local coordinates are relative to the AW parent, in blocks. */
final class CarLayout {
    static final Gson JSON = new GsonBuilder().disableHtmlEscaping().create();
    static final Path DIRECTORY = FMLPaths.CONFIGDIR.get().resolve("omiya_assembly");
    // OSP 1.0.41 adds the serialized field and both editor/export hooks together.
    static final boolean GANGWAYS = java.util.Arrays.stream(Part.class.getInterfaces())
            .anyMatch(type -> type.getName().equals("com.crystaelix.simurail.addon.client.GangwayAssembly$Part"));

    enum Kind {
        BOGEY("转向架"), COUPLER("车钩"), PANTOGRAPH("受电弓"),
        WHITE("白灯"), RED("红灯"), STRIP("灯管"), DISPLAY("行先表示器"), INSTRUMENT("自定义仪表"),
        TRAIN_CONTROL("总控制器 · 全模拟", "train_control", "列车总控", ""),
        DUAL_SOCKET("双口重联插座", "dual_coupling_socket", "", ""),
        LEFT_DOORS("左侧车门", "blackswitch", "", ""),
        RIGHT_DOORS("右侧车门", "blackswitch", "", ""),
        ROOM_SWITCH("客室灯", "blackswitch", "", ""),
        PANTO_SWITCH("受电弓", "blackswitch", "受电弓", ""),
        SINGLE_VALVE("自阀 · SV", "singlevalve", "自阀", "l_air_sv"),
        MULTI_VALVE("单阀 · MV", "multivalve", "单阀", "l_air_mv"),
        NOTCH("挡位式自阀", "m_brake_controller", "挡位式自阀", "l_auto_mv"),
        AUTO("自动驾驶", "blackswitch", "自动驾驶", ""),
        SMOKE_STOP("排烟抑制", "blackswitch", "排烟抑制", ""),
        ROLE("本务开关 · SG", "blackswitch", "本务开关", "l_air_sg"),
        PUMP("风泵开关 · CP", "blackswitch", "风泵开关", "l_air_cp"),
        CUT_IN("切入开关 · CI", "blackswitch", "切入开关", "c_air_ci"),
        EMERGENCY("非常开关 · EV", "blackswitch", "非常开关", "c_air_ev");

        final String label;
        final String module, source, target;
        Kind(String label) { this(label, "", "", ""); }
        Kind(String label, String module, String source, String target) {
            this.label = label;
            this.module = module;
            this.source = source;
            this.target = target;
        }
        boolean panel() { return this != BOGEY && this != COUPLER && this != PANTOGRAPH; }
        boolean brakeControl() { return !target.isEmpty(); }
        boolean toggle() { return module.equals("blackswitch"); }
        boolean doorControl() { return this == LEFT_DOORS || this == RIGHT_DOORS; }
    }

    enum Brake {
        NONE("无"),
        LOCO("机车  MV + SV + SG + CP", Kind.MULTI_VALVE, Kind.SINGLE_VALVE, Kind.ROLE, Kind.PUMP),
        STEAM("蒸汽机车  自弁 MV + 単弁 SV + SG + CP", Kind.MULTI_VALVE, Kind.SINGLE_VALVE, Kind.ROLE, Kind.PUMP),
        CONTROL("动车控制车  MV + SG + CP", Kind.MULTI_VALVE, Kind.ROLE, Kind.PUMP),
        STEPPED("挡位式自阀 + SG + CP", Kind.NOTCH, Kind.ROLE, Kind.PUMP),
        SMALL("小车  SV + SG + CP", Kind.SINGLE_VALVE, Kind.ROLE, Kind.PUMP),
        CAR("车厢  CI + EV", Kind.CUT_IN, Kind.EMERGENCY);

        final String label;
        final List<Kind> controls;

        Brake(String label, Kind... controls) {
            this.label = label;
            this.controls = List.of(controls);
        }
    }

    record Buffer(int travel,int frequency,int damping) {
        Buffer {
            if (travel<20 || travel>200 || frequency<100 || frequency>600 || damping<20 || damping>150)
                throw new IllegalArgumentException("车钩缓冲器需要行程 20–200、频率 100–600、阻尼 20–150");
        }
    }

    static final class Part {
        Double jumperLength;
        boolean verticalOnly;
        boolean hideRelay;
        Integer suspensionStrength, pitchMM;
        Buffer buffer;
        Kind kind;
        String model = "";
        String steamAxle = "";
        BogeyAudio audio;
        boolean tenderSupply;
        String animation = "";
        String images = "";
        String instrument = "";
        String name = "";
        String circuit = "";
        java.util.Map<String,Integer> keys;
        DriveProfile traction;
        Double service_deceleration;
        Double front_offset;
        Double rear_offset;
        boolean locomotive;
        JsonObject extra;
        int x, y, z, axles = 2, spacing = 40;
        boolean reverse, electric;
        double dx, dy, dz, pitch, yaw, roll;
        double axleOffset;
        int animationRate = 100, revolutions = 1;
        boolean invert;
        double width = 1, height = 1;
        double socketSpacing = .25;
        boolean openSockets;
        String hook = "shibata";

        private Part() {}

        Part(Kind kind, int y, int z) {
            this.kind = kind;
            this.y = y;
            this.z = z;
            reverse = z > 0;
            keys = switch (kind) {
                case TRAIN_CONTROL -> java.util.Map.of("open_gui",71);
                case AUTO -> java.util.Map.of("press",265,"close",264);
                case SINGLE_VALVE -> java.util.Map.of("increase",59,"decrease",39);
                case MULTI_VALVE -> java.util.Map.of("increase",91,"decrease",93);
                case ROLE -> java.util.Map.of("press",321);
                case PUMP -> java.util.Map.of("press",322);
                case LEFT_DOORS -> java.util.Map.of("press",324,"close",325);
                case RIGHT_DOORS -> java.util.Map.of("press",326,"close",325);
                default -> null;
            };
            if (kind == Kind.DISPLAY) {
                width = 12;
                height = 6;
            } else if (kind == Kind.STRIP) {
                width = .1;
                height = 1.5;
                pitch = -90;
            }
        }

        BlockPos pos() { return new BlockPos(x,y,z); }
        Direction facing() { return reverse ? Direction.SOUTH : Direction.NORTH; }

        JsonObject gangway() {
            if (kind != Kind.COUPLER || !GANGWAYS) return null;
            return JSON.toJsonTree(this).getAsJsonObject().getAsJsonObject("gangway");
        }
        String title() {
            String side = kind.panel() ? "" : (reverse ? "后" : "前");
            String label=kind==Kind.INSTRUMENT && !instrument.isBlank()?instrument:kind.label;
            if (!name.isBlank()) label=name;
            return side + label + "  " + x + "  " + y + "  " + z;
        }

        void validate() {
            if (jumperLength!=null && (kind!=Kind.DUAL_SOCKET || !Double.isFinite(jumperLength) || jumperLength<0))
                throw new IllegalArgumentException("jumperLength 仅供双口插座使用，长度须非负");
            if (buffer!=null && kind!=Kind.COUPLER) throw new IllegalArgumentException("buffer 仅供车钩使用");
            if ((verticalOnly || suspensionStrength!=null || pitchMM!=null) && kind!=Kind.BOGEY)
                throw new IllegalArgumentException("悬挂参数仅供转向架使用");
            if (pitchMM!=null && (pitchMM<0 || pitchMM>50))
                throw new IllegalArgumentException("pitchMM 取值 0–50");
            if (name == null || name.length()>48 || name.contains(" - ") || name.chars().anyMatch(Character::isISOControl))
                throw new IllegalArgumentException("元件名限 48 字，不能含控制字符或通道分隔符「 - 」");
            if (keys != null) keys.forEach((action, key) -> {
                boolean audioKey = kind == Kind.TRAIN_CONTROL && ("horn".equals(action) || "bell".equals(action));
                if ((!audioKey && !List.of("increase","decrease","up","down","press","close","open_gui").contains(action)) || key == null
                        || !com.shanhaii.omiyadashpanels.controls.KeyBindingValue.isValidKey(key))
                    throw new IllegalArgumentException("无效仪表按键 " + action);
            });
            if (circuit == null || !List.of("", "SG", "CP", "PANTO").contains(circuit) || !circuit.isEmpty() && kind != Kind.INSTRUMENT)
                throw new IllegalArgumentException("自定义开关线路需为 SG 或 CP");
            if (model==null || images==null || animation==null || hook==null || instrument==null)
                throw new IllegalArgumentException("部件字段为空");
            if (kind==Kind.INSTRUMENT && !instrument.matches("[\\p{L}\\p{N}_-][\\p{L}\\p{N}_ .-]{0,95}"))
                throw new IllegalArgumentException("请选择仪表包");
            if (kind==Kind.COUPLER && !hook.equals("shibata") && !hook.equals("knuckle"))
                throw new IllegalArgumentException("无效车钩类型");
            if (kind == null || Math.abs((long)x)>128 || Math.abs((long)y)>128 || Math.abs((long)z)>128)
                throw new IllegalArgumentException("设备位置超出范围");
            for (double value : new double[]{dx, dy, dz, pitch, yaw, roll, width, height}) {
                if (!Double.isFinite(value) || Math.abs(value)>360) throw new IllegalArgumentException("设备参数无效");
            }
            int minAxles = "idler".equals(steamAxle) ? 1 : 2;
            if (kind==Kind.BOGEY && (axles<minAxles || axles>5 || spacing<1 || spacing>256))
                throw new IllegalArgumentException("轴数 "+minAxles+"–5，轴距 1–256 BB");
            if (!Double.isFinite(axleOffset) || Math.abs(axleOffset)>1)
                throw new IllegalArgumentException("轴心偏移范围为 -1 到 1 格");
            if (animationRate<1 || animationRate>400 || revolutions<1 || revolutions>16)
                throw new IllegalArgumentException("转速 1–400%，每周期 1–16 圈");
            if (kind == Kind.DUAL_SOCKET && (!Double.isFinite(socketSpacing) || socketSpacing < 3.0/16 || socketSpacing > 2))
                throw new IllegalArgumentException("双口间距应为 3 至 32 BB");
            if (kind==Kind.DISPLAY && (width<1 || width>16 || height<1 || height>12))
                throw new IllegalArgumentException("屏宽 1–16，高 1–12 BB");
            if (kind==Kind.STRIP && (width<.001 || width>4 || height<.001 || height>4))
                throw new IllegalArgumentException("灯管边长 0.001–4 格");
            if ((kind==Kind.WHITE || kind==Kind.RED) && (width<.25 || width>4))
                throw new IllegalArgumentException("灯径倍率 0.25–4");
            if (images.length()>8192) throw new IllegalArgumentException("图片地址过长");
            if (!images.isBlank()) {
                var urls = images.split("[,\\n]");
                if (urls.length>16) throw new IllegalArgumentException("行先最多 16 帧");
                for (var url: urls) if (!url.strip().matches("https?://.+"))
                    throw new IllegalArgumentException("行先需要 http 或 https 地址");
            }
        }
    }

    record DriveProfile(double power, double force, double brake, double speed,
                        double response, double adhesion, double acceleration, int sound) {}

    record CarPhysics(double mass_t, double power_kw, double force_kn, double brake_kn, double emergency) {
        net.minecraft.nbt.CompoundTag save() {
            if (!(mass_t > 0 && power_kw >= 0 && force_kn >= 0 && brake_kn >= 0 && emergency > 0)
                    || !Double.isFinite(mass_t + power_kw + force_kn + brake_kn + emergency))
                throw new IllegalArgumentException("车辆质量、牵引或制动参数无效");
            var tag = new net.minecraft.nbt.CompoundTag();
            tag.putDouble("mass_t", mass_t);
            tag.putDouble("power_kw", power_kw);
            tag.putDouble("force_kn", force_kn);
            tag.putDouble("brake_kn", brake_kn);
            tag.putDouble("emergency", emergency);
            return tag;
        }
    }

    CarPhysics carPhysics;
    record SteamDevice(String type, int x, int y, int z, String facing, int[] transform, String channel) {}
    List<SteamDevice> steamDevices = new ArrayList<>();
    boolean relayDoors;
    boolean hotStart;
    int firemanSeat;
    int conductorSeat;
    int conductorSides = 3;
    JsonObject steam;
    JsonObject steam_tender;
    transient Path projectRoot;
    String name = "单节车";
    List<Part> parts = new ArrayList<>();
    JsonObject cabin;
    boolean transparentPanels = true;
    boolean cabTelemetry;
    Brake brake = Brake.NONE;
    private Boolean smallBrake; // link.1 projects

    void selectBrake(Brake selected) throws IOException {
        var next = new ArrayList<>(parts);
        next.removeIf(part -> part.kind.brakeControl() && !selected.controls.contains(part.kind));
        var desk = parts.stream().filter(p -> p.kind == Kind.INSTRUMENT).findFirst().orElse(null);
        for (var kind : selected.controls) {
            if (kind == Kind.NOTCH && hasCombinedLever()) {
                next.removeIf(p -> p.kind == Kind.NOTCH);
                continue;
            }
            String circuit = kind == Kind.ROLE ? "SG" : kind == Kind.PUMP ? "CP" : "";
            if (!circuit.isEmpty() && next.stream().anyMatch(p -> circuit.equals(p.circuit))) {
                next.removeIf(p -> p.kind == kind);
                continue;
            }
            if (next.stream().anyMatch(p -> p.kind == kind)) continue;
            if (kind == Kind.SINGLE_VALVE || kind == Kind.MULTI_VALVE) {
                String expected = kind == Kind.SINGLE_VALVE ? "ENGINE_VALVE" : "TRAIN_VALVE";
                boolean custom = false;
                for (var part : parts) {
                    if (part.kind == Kind.INSTRUMENT && CabInstruments.read(projectRoot,part.instrument)
                            .definition().template.name().equals(expected)) custom = true;
                }
                if (custom) continue;
            }
            // Use a free sill panel in cars without a desk. Real offsets remain editable.
            var part = new Part(kind, 0, -1);
            part.hideRelay = selected == Brake.CAR && desk == null;
            if (desk != null) {
                part.x = desk.x;
                part.y = desk.y;
                part.z = desk.z;
                part.reverse = desk.reverse;
                part.dx = desk.dx;
                part.dy = desk.dy;
                part.dz = desk.dz;
            }
            if (kind.toggle()) {
                part.dx += kind == Kind.ROLE || kind == Kind.CUT_IN ? 0.5625 : 0.6875;
            } else {
                part.pitch = -90;
                part.dx += kind == Kind.SINGLE_VALVE ? 0.165 : -0.565;
                part.dy -= 0.112;
                part.dz += 0.075;
            }
            next.add(part);
        }
        if (next.size()>512) throw new IOException("装配部件过多");
        parts = next;
        brake = selected;
    }

    private boolean hasCombinedLever() throws IOException {
        for (var part : parts) {
            if (part.kind == Kind.INSTRUMENT && CabInstruments.combined(CabInstruments.read(projectRoot,part.instrument)))
                return true;
        }
        return false;
    }

    static CarLayout defaults(Skin skin) {
        var layout = new CarLayout();
        layout.parts.add(new Part(Kind.BOGEY,0,-8));
        layout.parts.add(new Part(Kind.BOGEY,0,8));
        layout.parts.add(new Part(Kind.COUPLER,0,-11));
        layout.parts.add(new Part(Kind.COUPLER,0,11));
        var doors = IntegratedDoorCatalog.from(skin);
        for (String key : List.of("A","B","C")) {
            if (doors.stream().anyMatch(d -> d.name().equals(key+"左1号客门"))) {
                var file = DIRECTORY.resolve("101-"+key+".json");
                if (Files.isRegularFile(file)) {
                    try { return load(file); }
                    catch (IOException ex) { throw new IllegalArgumentException("101 装配参数损坏",ex); }
                }
            }
        }
        return layout;
    }

    static CarLayout load(Path file) throws IOException {
        return load(file,null);
    }

    static CarLayout load(Path file, Path root) throws IOException {
        if (Files.size(file)>256*1024) throw new IOException("装配表过大");
        return parse(Files.readString(file),root);
    }

    static CarLayout parse(String data) throws IOException {
        return parse(data,null);
    }

    private static CarLayout parse(String data,Path root) throws IOException {
        var tree = JsonParser.parseString(data);
        var layout = JSON.fromJson(tree,CarLayout.class);
        if (layout == null || layout.name==null || layout.parts == null || layout.parts.contains(null)
                || layout.parts.size()>512) throw new IOException("无效装配表");
        var parts = tree.getAsJsonObject().getAsJsonArray("parts");
        layout.projectRoot = root;
        for (int i=0; i<layout.parts.size(); i++) {
            Part part = layout.parts.get(i);
            part.validate();
            var config = parts.get(i).getAsJsonObject().get("gangway");
            if (config == null || config.isJsonNull()) continue;
            if (part.kind != Kind.COUPLER) throw new IOException("风挡需绑定到车钩部件");
            if (part.gangway() == null) throw new IOException("装配表含风挡，请加载 OSP 1.0.41 或更高版本");
        }
        layout.validateAudio();
        if (layout.brake == null) throw new IOException("未知制动预设");
        if (Boolean.TRUE.equals(layout.smallBrake)) layout.brake = Brake.SMALL;
        layout.smallBrake=null;
        if (layout.brake != Brake.NONE) layout.selectBrake(layout.brake);
        if (layout.cabin != null && !layout.driverOnly()) PassengerCabin.encode(layout.cabin);
        return layout;
    }

    void validateAudio() {
        int diesels = 0, horns = 0, bells = 0;
        for (Part part : parts) {
            var audio = part.audio;
            if (audio == null) continue;
            if (part.kind != Kind.BOGEY) throw new IllegalArgumentException("audio 仅可用于转向架 BOGEY");
            if (!audio.diesel().equals("off")) diesels++;
            if (!audio.horn().equals("off")) horns++;
            if (audio.bell() > 0) bells++;
        }
        if (diesels > 1 || horns > 1 || bells > 1)
            throw new IllegalArgumentException("每节车的柴油机、鸣笛、车钟音效各限一个转向架");
    }

    boolean driverOnly() {
        return (brake == Brake.STEAM || brake == Brake.LOCO) && cabin != null && cabin.has("cab")
                && (!cabin.has("doors") || cabin.getAsJsonArray("doors").isEmpty());
    }

    String fileName() {
        var safe = name.strip().replaceAll("[^\\p{L}\\p{N} _.-]","_");
        if (safe.isBlank() || safe.startsWith(".") || safe.length()>64) throw new IllegalArgumentException("请输入有效的车型名");
        return safe;
    }

    static String display(String id) {
        if (id.isBlank()) return "原生";
        return id.replaceFirst("-[a-f0-9]{16}$","");
    }
}
