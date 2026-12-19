package jp.omiyalab.trainlighting.assembly;

import com.crystaelix.simurail.addon.bbmodel.BbModelPackages;
import com.crystaelix.simurail.addon.bbmodel.BlueprintModelArchive;
import com.crystaelix.simurail.addon.client.bbmodel.BbModelLibrary;
import com.crystaelix.simurail.addon.client.bbmodel.CeePantographSkin;
import dev.rew1nd.sableschematicapi.blueprint.SableBlueprint;
import dev.ryanhcode.sable.companion.math.BoundingBox3d;
import dev.ryanhcode.sable.companion.math.BoundingBox3i;
import dev.ryanhcode.sable.companion.math.Pose3d;
import jp.omiyalab.trainlighting.vehicle.PlacedDoors;
import jp.omiyalab.trainlighting.compat.VehicleDoorCable;
import moe.plushie.armourers_workshop.core.math.OpenVector3f;
import moe.plushie.armourers_workshop.core.data.SkinBlockPlaceContext;
import moe.plushie.armourers_workshop.core.math.OpenRectangle3i;
import moe.plushie.armourers_workshop.core.skin.Skin;
import moe.plushie.armourers_workshop.core.skin.SkinDescriptor;
import moe.plushie.armourers_workshop.core.skin.SkinTypes;
import moe.plushie.armourers_workshop.core.skin.serializer.SkinSerializer;
import moe.plushie.armourers_workshop.core.utils.TagSerializer;
import moe.plushie.armourers_workshop.init.ModBlocks;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.fml.loading.FMLPaths;
import org.joml.Vector3d;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;

final class CarBlueprint {
    private final Map<BlockPos,BlockState> blocks = new LinkedHashMap<>();
    private final List<CompoundTag> entities = new ArrayList<>();
    private final Map<BlockPos,Integer> entityIds = new HashMap<>();
    private final ListTag painted = new ListTag();
    private final ListTag cables = new ListTag();
    private final CompoundTag panelData = new CompoundTag();
    private BlockPos brakeHost;
    private final ListTag couplings = new ListTag();
    private final Set<String> models = new TreeSet<>();
    private record Gangway(BlockPos mount, BlockState state, CompoundTag tag) {}
    private final List<Gangway> gangways = new ArrayList<>();

    static Path export(Skin skin, CarLayout layout) throws IOException {
        return export(skin,layout,FMLPaths.GAMEDIR.get().resolve("Sable-Schematics"),null);
    }

    static Path export(Skin skin, CarLayout layout, Path directory, CompoundTag project) throws IOException {
        if (skin.type()!=SkinTypes.BLOCK || skin.parts().isEmpty()) throw new IOException("请先导入方块车体");
        var car = new CarBlueprint();
        // Manual assembly can change the instrument after selecting the brake preset.
        if (layout.brake == CarLayout.Brake.STEPPED) layout.selectBrake(layout.brake);
        layout.validateAudio();
        for (var part : layout.parts) {
            part.validate();
            car.requireModel(part);
        }
        var devices = new CarDevices(car);
        if (layout.parts.stream().filter(p -> p.tenderSupply).count()>1)
            throw new IOException("煤水车仅允许一个存量插座");
        devices.install(layout);
        car.connectPantographs(layout, devices);
        if (layout.brake == CarLayout.Brake.STEAM) car.installSteam(layout,devices);
        car.shell(skin);
        if (!layout.relayDoors) car.connectDoors(skin,layout);
        if (layout.brake != CarLayout.Brake.NONE) car.installBrakes(layout);
        car.installGangways();
        CabInstruments.embed(car.entities.get(car.entityIds.get(BlockPos.ZERO)),devices.instruments.values());
        car.frame(layout.parts);
        var mounts=new CompoundTag();
        if (project != null) mounts.put("VehiclePack",project);
        if (!car.couplings.isEmpty()) mounts.put("BrakePairs", car.couplings.copy());
        if (layout.parts.stream().anyMatch(p -> p.kind == CarLayout.Kind.TRAIN_CONTROL)) {
            var vehicle = PlacedDoors.defaultModel(skin);
            if (vehicle == null || layout.cabin == null || !layout.cabin.has("cab"))
                throw new IOException("总控需要车型座面和乘务驾驶位 cab.seat");
            PassengerCabin.assignSeats(mounts,layout,vehicle);
            car.connectMaster(layout);
        }
        if (layout.cabTelemetry || layout.parts.stream().anyMatch(p -> p.kind == CarLayout.Kind.ROOM_SWITCH))
            car.connectInstruments(devices,mounts);
        mounts.putLongArray("Cells",car.blocks.entrySet().stream()
                .filter(entry->AssemblyClearance.eligible(entry.getValue()))
                .mapToLong(entry->entry.getKey().asLong()).toArray());
        car.entities.get(car.entityIds.get(BlockPos.ZERO)).put(AssemblyClearance.KEY,mounts);
        var blueprint = car.build(layout);
        var tag = blueprint.save();
        var verified = SableBlueprint.load(tag);
        if (verified.subLevels().size()!=1 || verified.blockEntityCount()!=car.entities.size()
                || !verified.subLevels().getFirst().unavailablePaletteIds().isEmpty())
            throw new IOException("蓝图方块回读失败");
        var savedEntities = verified.subLevels().getFirst().blockEntities();
        for (var part : layout.parts) {
            if (part.audio == null) continue;
            var saved = savedEntities.get(car.entityIds.get(part.pos()));
            if (!net.minecraft.nbt.NbtUtils.compareNbt(part.audio.settings(), saved, false))
                throw new IOException("转向架音效回读失败 " + part.pos().toShortString());
        }
        Files.createDirectories(directory);
        Path temp = Files.createTempFile(directory,".assembly-", ".tmp");
        try {
            NbtIo.writeCompressed(tag,temp);
            if (Files.size(temp)>80L*1024*1024) throw new IOException("单节蓝图合计超过 80 MiB");
            String name = layout.fileName();
            for (int index=1;index<10000;index++) {
                Path file=directory.resolve(name+(index==1?"":"-"+index)+".nbt");
                try { return Files.move(temp,file); }
                catch (FileAlreadyExistsException ignored) { /* Keep the existing blueprint. */ }
            }
            throw new IOException("请更换车型名");
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private void requireModel(CarLayout.Part part) throws IOException {
        if (part.kind.panel() || part.model.isBlank()) return;
        String id = part.model;
        if (!BbModelPackages.isId(id) || !BbModelLibrary.isRenderable(id))
            throw new IOException("缺少模型 "+CarLayout.display(id));
        if (part.kind==CarLayout.Kind.PANTOGRAPH && !CeePantographSkin.validationError(id).isEmpty())
            throw new IOException("弓模型需要 raise 动画和 contact 组");
        if (!part.animation.isEmpty() && !BbModelLibrary.animationNames(id).contains(part.animation))
            throw new IOException("模型缺少动画 "+part.animation);
        part.model=BbModelLibrary.ensureConfiguredPackage(id);
        models.add(part.model);
    }

    void add(BlockPos pos, BlockState state, CompoundTag data) {
        // OSP submits gangways while installing hooks, before the skin and air lines.
        if (data.contains("OmiyaGangwayHook")) {
            gangways.add(new Gangway(pos,state,data));
            return;
        }
        place(pos,state,data);
    }

    private void place(BlockPos pos, BlockState state, CompoundTag data) {
        if (blocks.putIfAbsent(pos,state)!=null)
            throw new IllegalArgumentException("设备占位重复 "+pos.toShortString());
        data.putInt("x",pos.getX());
        data.putInt("y",pos.getY());
        data.putInt("z",pos.getZ());
        entityIds.put(pos,entities.size());
        entities.add(data);
    }

    private void installGangways() throws IOException {
        // Reserve exact requests first so a relocated floor cannot take another free mount.
        var displaced = new ArrayList<Gangway>();
        for (var item : gangways) {
            if (blocks.containsKey(item.mount())) displaced.add(item);
            else place(item.mount(),item.state(),item.tag());
        }
        for (var item : displaced) {
            var tag = item.tag();
            var desired = item.mount();
            var hook = desired.offset(NbtUtils.readBlockPos(tag,"OmiyaGangwayHook").orElseThrow());
            // In the car frame OSP adds the offset to the floor block for rendering,
            // ray picks and walking. Moving the block must preserve all three origins.
            double x = desired.getX()+tag.getDouble("OmiyaGangwayX");
            double y = desired.getY()+tag.getDouble("OmiyaGangwayY");
            double z = desired.getZ()+tag.getDouble("OmiyaGangwayZ");
            BlockPos best = null;
            for (var candidate : BlockPos.betweenClosed(hook.offset(-8,-8,-8),hook.offset(8,8,8))) {
                if (candidate.getY()<0 || candidate.distSqr(hook)>64 || blocks.containsKey(candidate)) continue;
                if (Math.abs(x-candidate.getX())>4 || Math.abs(y-candidate.getY())>4
                        || Math.abs(z-candidate.getZ())>4) continue;
                if (best==null || candidate.distSqr(desired)<best.distSqr(desired)) best=candidate.immutable();
            }
            if (best==null) throw new IOException("车钩 "+hook.toShortString()+" 附近没有可用的风挡安装格");
            tag.put("OmiyaGangwayHook",NbtUtils.writeBlockPos(hook.subtract(best)));
            tag.putDouble("OmiyaGangwayX",x-best.getX());
            tag.putDouble("OmiyaGangwayY",y-best.getY());
            tag.putDouble("OmiyaGangwayZ",z-best.getZ());
            place(best,item.state(),tag);
        }
    }

    private void installBrakes(CarLayout layout) {
        var brake = layout.brake;
        var bogeys = layout.parts.stream().filter(p -> p.kind==CarLayout.Kind.BOGEY)
                .mapToInt(p -> p.z).summaryStatistics();
        var targets = new ArrayList<String>();
        if (brake == CarLayout.Brake.SMALL) targets.add("small_l_air");
        for (var control : brake.controls) targets.add(control.target);
        var cells = new ArrayList<BlockPos>();
        for (int z=bogeys.getMin()+1; z<bogeys.getMax(); z++) {
            for (int x : new int[]{0,-1,1}) {
                var pos = new BlockPos(x,0,z);
                if (!blocks.containsKey(pos)) cells.add(pos);
            }
        }
        // Keep the brake host near the centre, using the longitudinal sill first.
        cells.sort(Comparator.comparingInt((BlockPos p) -> Math.abs(p.getX()))
                .thenComparingInt(p -> Math.abs(p.getZ())));
        if (cells.size()<targets.size())
            throw new IllegalArgumentException("两架之间需留 "+targets.size()+" 格安装制动");
        int emergency=targets.indexOf(CarLayout.Kind.EMERGENCY.target);
        if (emergency>=0) {
            // Keep EV independent of adjacent panels and of CI's powered input.
            var isolated=cells.stream().skip(emergency).filter(pos -> isolatedValve(pos,cells.subList(0,emergency)))
                    .findFirst().orElseThrow(() -> new IllegalArgumentException("两架间需给非常阀留出远离开关面板的独立位置"));
            Collections.swap(cells,emergency,cells.indexOf(isolated));
        }
        for (int i=0;i<targets.size();i++) {
            var pos = cells.get(i);
            var state = CarDevices.state("railbrakes:"+targets.get(i),Direction.NORTH);
            var data = CarDevices.defaults(state,pos);
            if (layout.hotStart && data.contains("bp") && data.contains("auxiliary")) {
                data.putDouble("bp",500);
                data.putDouble("auxiliary",500);
                data.putDouble("bc",0);
                if (brake == CarLayout.Brake.STEAM || brake == CarLayout.Brake.LOCO) {
                    data.putDouble("mr",850);
                }
            }
            add(pos,state,data);
            paint(pos);
        }
        brakeHost = cells.getFirst();
        for (var control : brake.controls) wire(control, cells.get(targets.indexOf(control.target)));
        if (brake == CarLayout.Brake.SMALL) return;
        for (var face : List.of(Direction.NORTH,Direction.SOUTH)) {
            var hooks = layout.parts.stream().filter(p -> p.kind==CarLayout.Kind.COUPLER
                    && p.facing()==face).toList();
            if (hooks.size()!=1) throw new IllegalArgumentException("贯通制动需要前后各一只车钩");
            connector(cells.getFirst(),hooks.getFirst(),face);
        }
    }

    private boolean isolatedValve(BlockPos pos,List<BlockPos> controls) {
        for (var control : controls) if (control.distManhattan(pos)<=1) return false;
        for (var side : Direction.values()) {
            var near=pos.relative(side);
            var state=blocks.get(near);
            // The shell advertises redstone capability on every proxy block.
            if (state!=null && !state.is(ModBlocks.SKINNABLE.get()) && state.isSignalSource()) return false;
            for (var panel:moduleNames.keySet()) if (panel.pos().equals(near)) return false;
        }
        return true;
    }

    private record Port(BlockPos pos, String name) {}
    private final Map<CarLayout.Part,String> moduleNames = new LinkedHashMap<>();
    private final Map<CarLayout.Kind,List<Port>> brakeOutputs = new EnumMap<>(CarLayout.Kind.class);

    private CompoundTag trainControl;
    private String combinedLever;

    void registerModule(CarLayout.Part part, CompoundTag module, boolean combined) {
        String name = module.getString("name");
        moduleNames.put(part,name);
        if (part.kind == CarLayout.Kind.TRAIN_CONTROL) trainControl = module;
        if (combined) {
            if (combinedLever != null) throw new IllegalArgumentException("挡位式自阀只能接一个联合手柄");
            combinedLever = name;
            brakeOutputs.computeIfAbsent(CarLayout.Kind.NOTCH,ignored->new ArrayList<>())
                    .add(new Port(part.pos(),name+" - BRAKE"));
            return;
        }
        if (part.kind == CarLayout.Kind.DUAL_SOCKET) {
            if (part.jumperLength!=null && part.jumperLength>0)
                PassengerCabin.parkJumper(panelData,part.pos(),module,part.jumperLength);
            else if (part.jumperLength==null && !part.openSockets)
                PassengerCabin.parkJumper(panelData,part.pos(),module,part.socketSpacing);
        }
        var control = switch (module.getString("type")) {
            case "reverser_addon:instrument_engine_valve" -> CarLayout.Kind.SINGLE_VALVE;
            case "reverser_addon:instrument_train_valve" -> CarLayout.Kind.MULTI_VALVE;
            case "reverser_addon:instrument_switch" -> switch (part.circuit) {
                case "SG" -> CarLayout.Kind.ROLE;
                case "CP" -> CarLayout.Kind.PUMP;
                default -> part.kind;
            };
            default -> part.kind;
        };
        if (!control.brakeControl()) return;
        String channel = part.circuit.isEmpty() ? "signal" : part.circuit;
        String output = control.toggle() ? name+" - "+channel : name;
        brakeOutputs.computeIfAbsent(control,ignored->new ArrayList<>()).add(new Port(part.pos(),output));
    }

    void connectCombinedLever() {
        if (combinedLever == null) return;
        if (trainControl == null) throw new IllegalArgumentException("联合手柄需要列车总控");
        PanelFixture.bindCombinedLever(trainControl,combinedLever);
    }

    private Port brakeOutput(CarLayout.Kind control) {
        var ports = brakeOutputs.getOrDefault(control,List.of());
        if (ports.isEmpty()) throw new IllegalArgumentException("缺少 "+control.label);
        if (ports.size()!=1) throw new IllegalArgumentException("重复的控制源 "+control.label);
        return ports.getFirst();
    }

    private void wire(CarLayout.Kind control, BlockPos target) {
        var port = brakeOutput(control);
        cable(port.pos(),port.name(),target,"");
    }

    private void connectDoors(Skin skin, CarLayout layout) throws IOException {
        var controls = layout.parts.stream().filter(p -> p.kind.doorControl()).toList();
        if (controls.isEmpty()) return;
        var vehicle = PlacedDoors.defaultModel(skin);
        if (vehicle == null) throw new IOException("门控需要车体客门");
        String heading = layout.cabin != null && layout.cabin.has("cab")
                ? layout.cabin.getAsJsonObject("cab").get("forward").getAsString() : "north";
        var forward = Direction.byName(heading);
        if (forward == null || !forward.getAxis().isHorizontal()) throw new IOException("驾驶位方向无效");
        var right = forward.getClockWise();
        var ports = vehicle.ports(OpenVector3f.ZERO);
        var wired = new HashSet<String>();
        for (var part : controls) {
            boolean left = part.kind == CarLayout.Kind.LEFT_DOORS;
            int count = 0;
            for (var group : vehicle.groups) {
                BlockPos target = null;
                for (String id : group.doors()) {
                    var spec = vehicle.doors.get(id);
                    var pos = ports.get(id);
                    if (spec == null || pos == null || !spec.door().name().contains("客门")) continue;
                    int side = pos.getX()*right.getStepX() + pos.getZ()*right.getStepZ();
                    if (side != 0 && left == (side < 0)) target = pos;
                }
                if (target == null) continue;
                if (!wired.add(group.id())) throw new IOException("左右客门不能共用门组 " + group.id());
                cable(part.pos(),moduleNames.get(part)+" - signal",target,VehicleDoorCable.INPUT+group.id());
                count++;
            }
            if (count == 0) throw new IOException(part.kind.label+" 没有可接线的客门");
        }
    }

    private void connectMaster(CarLayout layout) throws IOException {
        var masters = layout.parts.stream().filter(p -> p.kind == CarLayout.Kind.TRAIN_CONTROL).toList();
        if (masters.size() != 1 || !layout.brake.controls.contains(CarLayout.Kind.ROLE))
            throw new IOException("单驾驶室需要一个总控及带 SG 的制动预设");
        var source = brakeOutput(CarLayout.Kind.ROLE);
        var master = masters.getFirst();
        cable(source.pos(),source.name(),master.pos(),moduleNames.get(master)+" - switch");
        if (layout.brake == CarLayout.Brake.STEAM || layout.brake == CarLayout.Brake.LOCO
                || layout.parts.stream().anyMatch(p -> p.kind == CarLayout.Kind.AUTO))
            cable(source.pos(),source.name(),master.pos(),moduleNames.get(master)+" - ats_enable");
        for (var part : layout.parts) if (part.kind == CarLayout.Kind.AUTO)
            cable(part.pos(),moduleNames.get(part)+" - signal",master.pos(),moduleNames.get(master)+" - auto_mode");
    }

    private void installSteam(CarLayout layout,CarDevices devices) throws IOException {
        var master = layout.parts.stream().filter(p -> p.kind == CarLayout.Kind.TRAIN_CONTROL)
                .findFirst().orElseThrow(() -> new IOException("蒸汽驾驶需要总控"));
        var whistle = layout.parts.stream().filter(p -> p.kind == CarLayout.Kind.INSTRUMENT
                && devices.instruments.get(p.instrument).definition().channels.stream()
                .anyMatch(c -> "STEAM_WHISTLE".equals(c.name))).findFirst();
        for (var device : layout.steamDevices) {
            var pos = new BlockPos(device.x(),device.y(),device.z());
            if (pos.distManhattan(BlockPos.ZERO)>128) throw new IOException("烟汽设备位置超范围");
            var facing = Direction.byName(device.facing());
            if (facing == null) throw new IOException("烟汽设备朝向错误");
            boolean horn = "horn".equals(device.type());
            boolean automatic = "automatic".equals(device.type());
            if (!horn && !automatic && !"manual".equals(device.type())) throw new IOException("未知烟汽设备");
            String id = horn ? "railbrakes:steamhorn" : "simurail_brake_weakener:"+device.type()+"_smoke_emitter";
            var block = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getOptional(
                    net.minecraft.resources.ResourceLocation.parse(id)).orElseThrow(() -> new IOException("缺少 "+id));
            var state = block.defaultBlockState();
            var full = net.minecraft.world.level.block.state.properties.BlockStateProperties.FACING;
            state = state.hasProperty(full) ? state.setValue(full,facing) : CarDevices.state(id,facing);
            var data = CarDevices.defaults(state,pos);
            if (!horn) {
                if (device.transform()==null || device.transform().length!=6) throw new IOException("喷口需六个变换值");
                data.putIntArray("OmiyaSmokeTransform",device.transform());
                if (automatic) data.putBoolean("OmiyaFourBeat",true);
            }
            add(pos,state,data);
            paint(pos);
            if (automatic) {
                var stop = layout.parts.stream().filter(p -> p.kind == CarLayout.Kind.SMOKE_STOP).findFirst();
                if (stop.isPresent()) cable(stop.get().pos(),moduleNames.get(stop.get())+" - signal",pos,"");
                continue;
            }
            boolean pull = "STEAM_WHISTLE".equals(device.channel());
            var source = pull ? whistle.orElseThrow(() -> new IOException("缺少汽笛拉环")) : master;
            cable(source.pos(),moduleNames.get(source)+" - "+device.channel(),pos,"");
        }
    }

    private void connectPantographs(CarLayout layout,CarDevices devices) {
        var bows=layout.parts.stream().filter(p -> p.kind==CarLayout.Kind.PANTOGRAPH).toList();
        if (bows.isEmpty()) return;
        var sources=new ArrayList<Port>();
        moduleNames.forEach((part,name) -> {
            if (part.kind==CarLayout.Kind.PANTO_SWITCH)
                sources.add(new Port(part.pos(),name+" - signal"));
            if (part.kind==CarLayout.Kind.INSTRUMENT) {
                var def=devices.instruments.get(part.instrument).definition();
                if (def.template.name().equals("SWITCH") && def.channels.stream().anyMatch(c -> c.name.equals("PANTO")))
                    sources.add(new Port(part.pos(),name+" - PANTO"));
            }
        });
        for (var bow:bows) {
            sources.stream().min(Comparator.comparingDouble(p -> p.pos().distSqr(bow.pos())))
                    .ifPresent(port -> cable(port.pos(),port.name(),bow.pos(),"",bow.facing()));
        }
    }

    private void cable(BlockPos from,String output,BlockPos to,String input) {
        cable(from,output,to,input,Direction.UP);
    }

    private void cable(BlockPos from,String output,BlockPos to,String input,Direction face) {
        var connection = new CompoundTag();
        connection.put("source_ref",blockRef(from));
        connection.put("sink_ref",blockRef(to));
        connection.putByte("direction",(byte)face.get3DDataValue());
        connection.putString("channel",output);
        connection.putString("sink_channel",input);
        cables.add(connection);
    }

    private void connectInstruments(CarDevices devices,CompoundTag mounts) {
        var switches = new HashMap<String,Port>();
        var gauges = new LinkedHashSet<BlockPos>();
        for (var entry : moduleNames.entrySet()) {
            var part = entry.getKey();
            String name = entry.getValue();
            if (part.kind == CarLayout.Kind.TRAIN_CONTROL) mounts.putLong("Master",part.pos().asLong());
            if (part.kind == CarLayout.Kind.ROOM_SWITCH) switches.put("ROOM",new Port(part.pos(),name+" - signal"));
            if (part.kind != CarLayout.Kind.INSTRUMENT) continue;
            var definition = devices.instruments.get(part.instrument).definition();
            if (definition.template.name().equals("SWITCH")) {
                for (var channel : definition.channels)
                    switches.put(channel.name,new Port(part.pos(),name+" - "+channel.name));
            }
        }
        moduleNames.forEach((part,name) -> {
            String light = switch (part.kind) {
                case WHITE -> "HEAD";
                case RED -> "TAIL";
                case STRIP -> "ROOM";
                default -> "";
            };
            var source = switches.get(light);
            if (source != null) cable(source.pos(),source.name(),part.pos(),name);
            if (part.kind != CarLayout.Kind.INSTRUMENT) return;
            var definition = devices.instruments.get(part.instrument).definition();
            if (!definition.template.name().equals("GAUGE")) return;
            gauges.add(part.pos());
            for (var channel : definition.channels) {
                String input = name+" - "+channel.name;
                if (Set.of("BC","MR","BP","IBC").contains(channel.source))
                    cable(brakeHost,channel.source,part.pos(),input);
                var toggle = switches.get(channel.source);
                if (toggle != null) cable(toggle.pos(),toggle.name(),part.pos(),input);
            }
        });
        mounts.putLongArray("GaugePanels",gauges.stream().mapToLong(BlockPos::asLong).toArray());
    }

    private void connector(BlockPos host, CarLayout.Part hook, Direction face) {
        BlockPos pos=null;
        for (int step=0;step<=2 && pos==null;step++) {
            for (int side : new int[]{1,-1,0}) {
                var candidate=hook.pos().offset(side,0,-face.getStepZ()*step);
                if (!blocks.containsKey(candidate) && !candidate.equals(BlockPos.ZERO)) {
                    pos=candidate;
                    break;
                }
            }
        }
        if (pos==null || (pos.getZ()-host.getZ())*face.getStepZ()<=0)
            throw new IllegalArgumentException("车钩附近需留 BP 接头位置 "+hook.pos().toShortString());
        var state=CarDevices.state("railbrakes:bp_connector",face);
        var data=CarDevices.defaults(state,pos);
        // Offset the visible connector beside the coupler even when the shell occupies its cell.
        var offset=hook.pos().subtract(pos);
        data.putInt("position_offset_x",offset.getX()*64+32);
        data.putInt("position_offset_y",offset.getY()*64+8);
        data.putInt("position_offset_z",offset.getZ()*64);
        add(pos,state,data);
        double distance=Math.sqrt(host.distSqr(hook.pos()));
        pipe(entities.get(entityIds.get(host)),face,pos,distance);
        pipe(data,face.getOpposite(),host,distance);
        BrakeCoupling.add(couplings,0,pos,hook.pos(),true);
    }

    private static void pipe(CompoundTag endpoint, Direction face, BlockPos other, double distance) {
        var links=endpoint.getCompound("railbrakes:blueprint_links");
        var target=new CompoundTag();
        target.putInt("sub_level_id",0);
        target.putLong("local_pos",other.asLong());
        target.putDouble("initial_distance",distance);
        target.putBoolean("linear",false);
        target.putBoolean("hidden",true);
        links.put(face.getSerializedName(),target);
        endpoint.put("railbrakes:blueprint_links",links);
    }

    private static CompoundTag blockRef(BlockPos pos) {
        var ref = new CompoundTag();
        ref.putInt("sub_level_id", 0);
        ref.put("local_pos", SableBlueprint.writeBlockPos(pos));
        return ref;
    }

    // A Sable body must be face-connected. Route the sill below the passenger
    // space. Occupied cells are part of the frame and keep their own renderer.
    private void frame(List<CarLayout.Part> parts) throws IOException {
        for (var part : parts) {
            if (part.kind == CarLayout.Kind.PANTOGRAPH) continue;
            var target = part.pos();
            for (int z=target.getZ(); z!=0; z-=Integer.signum(z))
                bridge(new BlockPos(0,0,z),false);
            for (int x=target.getX(); x!=0; x-=Integer.signum(x))
                bridge(new BlockPos(x,0,target.getZ()),true);
        }
        var remaining = new LinkedHashSet<>(blocks.keySet());
        var queue = new ArrayDeque<BlockPos>();
        queue.add(BlockPos.ZERO);
        remaining.remove(BlockPos.ZERO);
        while (!remaining.isEmpty()) {
            while (!queue.isEmpty()) {
                var cell = queue.removeFirst();
                for (var side : Direction.values()) {
                    var next = cell.relative(side);
                    if (remaining.remove(next)) queue.add(next);
                }
            }
            if (remaining.isEmpty()) break;
            // Support separated devices and disconnected AW hit cells without
            // overwriting a door, seat, panel or the parent.
            var start = remaining.iterator().next();
            var end = blocks.keySet().stream().filter(p -> !remaining.contains(p))
                    .min(Comparator.comparingInt(start::distManhattan)).orElseThrow();
            var pos = start;
            while (!pos.equals(end)) {
                boolean across = pos.getX()!=end.getX();
                if (across) pos=pos.offset(Integer.signum(end.getX()-pos.getX()),0,0);
                else if (pos.getZ()!=end.getZ()) pos=pos.offset(0,0,Integer.signum(end.getZ()-pos.getZ()));
                else pos=pos.offset(0,Integer.signum(end.getY()-pos.getY()),0);
                bridge(pos,across);
            }
            remaining.remove(start);
            queue.add(start);
        }
    }

    private void bridge(BlockPos pos, boolean across) throws IOException {
        if (blocks.containsKey(pos)) return;
        if (painted.size()>=4096) throw new IOException("连接跨度过大");
        String id = across ? "create:copycat_panel" : "create:railway_casing";
        var state = BuiltInRegistries.BLOCK.getOptional(ResourceLocation.parse(id))
                .orElseThrow(() -> new IOException("缺少 "+id)).defaultBlockState();
        if (across) {
            state = state.setValue(BlockStateProperties.FACING,Direction.UP);
            add(pos,state,CarDevices.defaults(state,pos));
        } else {
            blocks.put(pos,state);
        }
        paint(pos);
    }

    void paint(BlockPos pos) {
        var item = new CompoundTag();
        item.put("ref",blockRef(pos));
        painted.add(item);
    }

    private void shell(Skin skin) throws IOException {
        var bytes = new ByteArrayOutputStream();
        SkinSerializer.writeToStream(skin,null,bytes);
        if (bytes.size()>AssemblySkin.LIMIT) throw new IOException("序列化车体超过 50 MiB");
        var positions = new LinkedHashMap<BlockPos,OpenRectangle3i>();
        positions.put(BlockPos.ZERO,OpenRectangle3i.ZERO);
        skin.blockBounds().forEach((pos,shape) ->
                positions.put(new BlockPos(pos.x(),pos.y(),pos.z()),new OpenRectangle3i(shape)));
        var vehicle=PlacedDoors.defaultModel(skin);
        if (vehicle!=null) {
            for (var pos:vehicle.placementCells()) positions.putIfAbsent(pos,OpenRectangle3i.ZERO);
        }
        for (var pos:positions.keySet()) {
            if (blocks.containsKey(pos)) throw new IOException("设备与车体重叠 "+pos.toShortString());
        }
        var descriptor=new SkinDescriptor("db:assembly"+UUID.randomUUID().toString().replace("-",""),SkinTypes.BLOCK);
        var state=ModBlocks.SKINNABLE.get().defaultBlockState();
        for (var entry : positions.entrySet()) {
            var pos=entry.getKey();
            var serializer=new TagSerializer();
            if (pos.equals(BlockPos.ZERO)) {
                var parent=new SkinBlockPlaceContext.ParentPart(pos,entry.getValue(),descriptor,skin);
                parent.setReferences(List.copyOf(positions.keySet()));
                parent.serialize(serializer);
                serializer.tag().putByteArray(AssemblySkin.CONTENT,bytes.toByteArray());
            } else {
                new SkinBlockPlaceContext.Part(pos,entry.getValue()).serialize(serializer);
            }
            var data=serializer.tag();
            data.putString("id","armourers_workshop:skinnable");
            add(pos,state,data);
        }
    }

    private SableBlueprint build(CarLayout layout) throws IOException {
        var palette=new ArrayList<BlockState>();
        var records=new ArrayList<SableBlueprint.BlockData>();
        BlockPos min=BlockPos.ZERO, max=BlockPos.ZERO;
        for (var entry:blocks.entrySet()) {
            var p=entry.getKey();
            min=new BlockPos(Math.min(min.getX(),p.getX()),Math.min(min.getY(),p.getY()),Math.min(min.getZ(),p.getZ()));
            max=new BlockPos(Math.max(max.getX(),p.getX()),Math.max(max.getY(),p.getY()),Math.max(max.getZ(),p.getZ()));
            var state=entry.getValue();
            if (!palette.contains(state)) palette.add(state);
            records.add(new SableBlueprint.BlockData(p,palette.indexOf(state),entityIds.getOrDefault(p,-1)));
        }
        var bounds=new BoundingBox3i(min,max);
        var extent=new BoundingBox3d(min.getX(),min.getY(),min.getZ(),max.getX()+1,max.getY()+1,max.getZ()+1);
        var body=new SableBlueprint.SubLevelData(0,UUID.randomUUID(),new Pose3d(),bounds,extent,
                BlockPos.ZERO,palette,records,entities,List.of(),new CompoundTag(),"");
        var data=panelData;
        if (layout.cabin != null && !layout.driverOnly()) PassengerCabin.append(data, layout.cabin);
        if (layout.parts.stream().anyMatch(p -> p.kind == CarLayout.Kind.TRAIN_CONTROL))
            PassengerCabin.bindDriver(data, layout);
        if (!couplings.isEmpty()) {
            var links = new CompoundTag();
            links.put("pairs",couplings);
            data.put(BrakeCoupling.ID.toString(),links);
        }
        if (!cables.isEmpty()) {
            var drive = new CompoundTag();
            drive.put("connections", cables);
            data.put("sable_schematic_api:drivebysable/cables", drive);
        }
        if (!painted.isEmpty()) {
            var paint = new CompoundTag();
            paint.put("positions",painted);
            data.put("sable_schematic_api:gunwood/painted_blocks",paint);
        }
        if (!models.isEmpty()) {
            var root=FMLPaths.CONFIGDIR.get().resolve("omiya_simurail");
            var archive=BlueprintModelArchive.exportModels(models,root.resolve("shared"),root.resolve("models"));
            if (!archive.getAllKeys().equals(models)) throw new IOException("部件模型收集不完整");
            var extra=new CompoundTag();
            extra.put("models",archive);
            data.put("simurail_brake_weakener:blueprint",extra);
        }
        return new SableBlueprint(new Vector3d(),extent,List.of(body),data);
    }
}
