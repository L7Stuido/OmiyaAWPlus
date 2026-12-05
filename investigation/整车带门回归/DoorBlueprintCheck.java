import dev.rew1nd.sableschematicapi.api.blueprint.*;
import dev.rew1nd.sableschematicapi.blueprint.SableBlueprint;
import dev.rew1nd.sableschematicapi.compat.BlueprintRefTags;
import dev.rew1nd.sableschematicapi.compat.drivebysable.DriveBySableBlueprintCompat;
import dev.ryanhcode.sable.companion.math.*;
import edn.lakeopossmc.drivebysable.cable.CableNetworkManager;
import jp.omiyalab.trainlighting.compat.VehicleDoorCable;
import jp.omiyalab.trainlighting.vehicle.VehicleDoorModel;
import moe.plushie.armourers_workshop.core.math.OpenVector3f;
import moe.plushie.armourers_workshop.core.skin.Skin;
import moe.plushie.armourers_workshop.core.skin.door.IntegratedDoorCatalog;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.*;
import net.minecraft.world.level.block.Blocks;
import org.joml.Vector3d;
import java.nio.file.*;
import java.util.*;

/** Use installed blueprint codecs, cable save event and placement maps in a disposable directory. */
final class DoorBlueprintCheck {
    private static final String CABLES = "sable_schematic_api:drivebysable/cables";
    private static final List<String> GROUPS = List.of("left", "right");
    private record Link(BlockPos source, String channel, BlockPos sink, String sinkChannel) {
        CompoundTag graphEntry() {
            var edge = new CompoundTag();
            edge.putLong("Source", source.asLong());
            edge.putLong("Sink", sink.asLong());
            edge.putByte("Direction", (byte)Direction.UP.get3DDataValue());
            edge.putString("Channel", channel);
            edge.putString("SinkChannel", sinkChannel);
            return edge;
        }
    }

    static void configureGroups(Skin skin, CompoundTag config) {
        var groups = new CompoundTag();
        var doors = IntegratedDoorCatalog.from(skin).stream().filter(d -> !d.needsReview()).toList();
        for (int i = 0; i < doors.size(); i++) {
            var members = new ListTag();
            members.add(StringTag.valueOf(doors.get(i).id()));
            var group = new CompoundTag();
            group.put("doors", members);
            groups.put(GROUPS.get(i), group);
        }
        config.put("groups", groups);
    }

    private static void loadGraph(CableNetworkManager graph, List<Link> edges) {
        var records = new ListTag();
        edges.forEach(link -> records.add(link.graphEntry()));
        var tag = new CompoundTag();
        tag.put("Connections", records);
        graph.load(tag);
    }

    static CompoundTag run(Skin skin, CompoundTag config, CompoundTag parent) throws Exception {
        var model = new VehicleDoorModel(skin, IntegratedDoorCatalog.from(skin), config);
        parent.put("OmiyaDoorPorts", model.portLayout());
        var markers = model.ports(OpenVector3f.ZERO);
        var sourceOrigin = new BlockPos(12000, 80, -4600);
        var bounds = new BoundingBox3i(-100, -100, -100, 100, 100, 100);
        var id = UUID.randomUUID();
        var pose = new Pose3d();
        var frame = new SubLevelSaveFrame(0, id, null, new BoundingBox3i(bounds).move(
                sourceOrigin.getX(), sourceOrigin.getY(), sourceOrigin.getZ()), sourceOrigin, pose);
        var save = new BlueprintSaveSession(null, new Vector3d(), new BoundingBox3d(bounds));
        save.addFrame(frame);
        var positions = new LinkedHashSet<BlockPos>();
        positions.add(BlockPos.ZERO);
        var edges = new ArrayList<Link>();
        var panel = new BlockPos(-6, 1, 3);
        positions.add(panel);
        for (var group : model.groups) {
            var local = markers.get(group.doors().getFirst());
            positions.add(local);
            var port = sourceOrigin.offset(local);
            var switchPos = sourceOrigin.offset(panel);
            edges.add(new Link(switchPos, group.id(), port, VehicleDoorCable.INPUT + group.id()));
            edges.add(new Link(port, VehicleDoorCable.OUTPUT + group.id(), switchPos, "lamp/" + group.id()));
        }
        var state = Blocks.STONE.defaultBlockState(); // Only the level palette is substituted in this headless fixture.
        var blocks = new ArrayList<SableBlueprint.BlockData>();
        for (var pos : positions) {
            int data = pos.equals(BlockPos.ZERO) ? 0 : -1;
            save.recordSavedBlock(frame, sourceOrigin.offset(pos), pos, state, null, data, data < 0 ? null : parent);
            blocks.add(new SableBlueprint.BlockData(pos, 0, data));
        }
        var graph = CableNetworkManager.get(null);
        loadGraph(graph, edges);
        DriveBySableBlueprintCompat.register();
        SableBlueprintEventRegistry.saveAfterBlocks(save);
        var sub = new SableBlueprint.SubLevelData(0, id, pose, bounds, sourceOrigin,
                List.of(state), blocks, List.of(parent), List.of(), new CompoundTag(), "DZ38");
        var original = new SableBlueprint(new Vector3d(), new BoundingBox3d(bounds), List.of(sub), save.globalExtraData());
        var file = Path.of("ordinary-dz38.nbt");
        NbtIo.writeCompressed(original.save(), file);
        var loaded = SableBlueprint.load(NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap()));
        var body = loaded.subLevels().getFirst();
        if (!body.blockEntities().getFirst().equals(parent) || loaded.blockCount() != positions.size())
            throw new AssertionError("ordinary blueprint lost entity or port");
        var wires = loaded.globalExtraData().getCompound(CABLES).getList("connections", Tag.TAG_COMPOUND);
        if (wires.size() != edges.size()) throw new AssertionError("Photomancy cable capture: " + wires);

        var placedEdges = new ArrayList<Link>();
        var copies = new ArrayList<jp.omiyalab.omiyadoors.animation.VehicleDoorState>();
        for (var origin : List.of(new BlockPos(8400, 5, 8100), new BlockPos(-9700, 200, 6400))) {
            var session = new BlueprintPlaceSession(null, new Vector3d(), loaded.globalExtraData());
            for (var block : body.blocks()) session.recordPlacedBlock(body.id(), body.sourceUuid(), null,
                    block.localPos(), origin.offset(block.localPos()), state, block.blockEntityDataId());
            var localEdges = new HashSet<Link>();
            for (var entry : wires) {
                var tag = (CompoundTag)entry;
                var source = session.mapPlacedBlock(BlueprintRefTags.read(tag, "source_ref").orElseThrow());
                var sink = session.mapPlacedBlock(BlueprintRefTags.read(tag, "sink_ref").orElseThrow());
                localEdges.add(new Link(source, tag.getString("channel"), sink, tag.getString("sink_channel")));
            }
            for (var edge : edges) {
                var expected = new Link(origin.offset(edge.source.subtract(sourceOrigin)), edge.channel,
                        origin.offset(edge.sink.subtract(sourceOrigin)), edge.sinkChannel);
                if (!localEdges.contains(expected)) throw new AssertionError("misrouted " + expected);
            }
            placedEdges.addAll(localEdges);
            var copy = model.newState();
            copy.restore(body.blockEntities().getFirst().getCompound("OmiyaDoorMotion").getCompound("Doors"), 1000);
            copies.add(copy);
        }
        loadGraph(graph, placedEdges);
        if (new HashSet<>(placedEdges).size() != 8) throw new AssertionError("shared car endpoints");
        for (var edge : placedEdges)
            if (!graph.containsConnection(edge.source, edge.sink, Direction.UP, edge.channel, edge.sinkChannel))
                throw new AssertionError("lost cable " + edge);
        var active = model.groups.stream().filter(g -> copies.getFirst().progress(g.doors().getFirst(), 1000) == .5)
                .findFirst().orElseThrow();
        copies.getFirst().restoreInputs(Map.of(active.id(), false), 1000);
        copies.get(1).restoreInputs(Map.of(), 1000);
        copies.getFirst().tick(1036, (door, a, b) -> false);
        if (copies.getFirst().closedSignal(active.id()) != 15 || copies.get(1).closedSignal(active.id()) != 0
                || copies.get(1).progress(active.doors().getFirst(), 1009) != .75)
            throw new AssertionError("cross-car motion or feedback");
        System.out.println("ordinary blueprint: installed Photomancy saved four cable edges; two independent placement maps, eight DriveBySable connections, separate feedback");
        return loaded.save();
    }
}
