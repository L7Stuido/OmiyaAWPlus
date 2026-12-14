package jp.omiyalab.omiyadoors.client.lighting;

import com.mojang.blaze3d.vertex.PoseStack;

import jp.omiyalab.omiyadoors.OmiyaDoors;
import jp.omiyalab.omiyadoors.animation.DoorDefinition;
import jp.omiyalab.omiyadoors.block.ConfigurableDoorBlockEntity;
import jp.omiyalab.omiyadoors.client.DoorPreviewState;
import jp.omiyalab.omiyadoors.client.lighting.DoorLighting.*;
import jp.omiyalab.omiyadoors.client.model.BbModelLoader;
import jp.omiyalab.omiyadoors.client.render.ConfigurableDoorRenderer;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.*;
import net.neoforged.neoforge.event.level.LevelEvent;

import org.joml.Matrix4d;
import org.joml.Matrix4f;
import org.joml.Vector3d;

import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

@EventBusSubscriber(modid = OmiyaDoors.MOD_ID, value = Dist.CLIENT)
public final class DoorLightingScene {
    private static final Map<ConfigurableDoorBlockEntity, State> LOADED = new IdentityHashMap<>();
    private static final boolean SABLE = ModList.get().isLoaded("sable");
    private static long generation;
    private static long renderFrame;

    private static final class State {
        Instance id;
        DoorDefinition definition;
        BlockState block;
        double progress;
        long sampledFrame = -1;
        List<Mesh> meshes = List.of();
        List<Matrix4f> nodes = List.of();
        final Matrix4d root = new Matrix4d();
        net.minecraft.world.entity.Entity carriage;

        void release() {
            if (id != null) DoorLighting.backend().release(id);
            id = null;
            definition = null;
            nodes = List.of();
            meshes = List.of();
        }
    }

    public static void loaded(ConfigurableDoorBlockEntity door) {
        LOADED.computeIfAbsent(door, unused -> new State());
    }

    public static void mounted(ConfigurableDoorBlockEntity door,net.minecraft.world.entity.Entity body) {
        LOADED.computeIfAbsent(door, unused -> new State()).carriage=body;
    }

    public static void removed(ConfigurableDoorBlockEntity door) {
        State s = LOADED.remove(door);
        if (s != null) s.release();
    }

    public static void releaseInstances() {
        LOADED.values().forEach(State::release);
    }

    @SubscribeEvent
    public static void unload(LevelEvent.Unload event) {
        if (event.getLevel() instanceof ClientLevel level) {
            LOADED.entrySet()
                    .removeIf(
                            e -> {
                                var body=e.getValue().carriage;
                                if (e.getKey().getLevel() != level && (body==null || body.level()!=level)) return false;
                                e.getValue().release();
                                return true;
                            });
            BbModelLoader.clear();
        }
    }

    @SubscribeEvent
    public static void frame(RenderFrameEvent.Pre frame) {
        renderFrame++;
        var backend = DoorLighting.backend();
        if (backend == null || !backend.enabled()) return;
        var level = Minecraft.getInstance().level;
        float partial = frame.getPartialTick().getGameTimeDeltaPartialTick(true);
        LOADED.entrySet().removeIf(entry -> {
            var door=entry.getKey();
            var state=entry.getValue();
            if (state.carriage!=null && !CreateMount.valid(state.carriage,door)) {
                state.release();
                return true;
            }
            var world=state.carriage==null ? door.getLevel() : state.carriage.level();
            if (world==level && world!=null && !door.isRemoved()) update(door,state,partial,backend);
            return false;
        });
    }

    @SubscribeEvent
    public static void tick(ClientTickEvent.Post event) {
        BbModelLoader.sweep(
                keep ->
                        LOADED.forEach(
                                (door, s) -> {
                                    keep.accept(door.definition());
                                    if (DoorPreviewState.isEditing(door))
                                        keep.accept(DoorPreviewState.definitionFor(door));
                                }));
    }

    private static void update(
            ConfigurableDoorBlockEntity door, State s, float partial, Backend backend) {
        var root = new Matrix4d();
        UUID body = s.carriage==null ? worldPose(door, partial, root) : CreateMount.pose(s.carriage,door,partial,root);
        var def = DoorPreviewState.definitionFor(door);
        var block = door.getBlockState();
        double progress = DoorPreviewState.progressFor(door, partial);
        s.sampledFrame = renderFrame;
        boolean rebuild = s.id == null || !Objects.equals(s.id.body(), body);
        if (rebuild || s.definition != def || s.block != block || s.progress != progress) {
            List<Mesh> meshes = new ArrayList<>();
            List<Matrix4f> nodes = new ArrayList<>();
            geometry(door, def, progress, meshes, nodes);
            if (!rebuild && s.definition != def) {
                rebuild = meshes.size() != s.meshes.size();
                for (int i = 0; !rebuild && i < meshes.size(); i++)
                    rebuild = meshes.get(i) != s.meshes.get(i);
            }
            if (rebuild) {
                s.release();
                s.id =
                        new Instance(
                                (s.carriage==null ? door.getLevel() : s.carriage.level()).dimension().location(),
                                body,
                                door.getBlockPos(),
                                ++generation);
                s.meshes = List.copyOf(meshes);
                backend.register(s.id, s.meshes);
            }
            for (int i = 0; i < nodes.size(); i++) {
                if (rebuild || !nodes.get(i).equals(s.nodes.get(i)))
                    backend.updateNode(s.id, i, nodes.get(i));
            }
            s.nodes = nodes;
            s.definition = def;
            s.progress = progress;
            s.block = block;
        }
        if (rebuild || !s.root.equals(root)) {
            s.root.set(root);
            backend.updateRoot(s.id, new Matrix4d(root));
        }
    }

    /**
     * The existing transition clock is wall-clock based. Reuse the exact sampled value for this
     * frame.
     */
    public static double drawProgress(ConfigurableDoorBlockEntity door, float partialTick) {
        var state = LOADED.get(door);
        if (state != null
                && state.id != null
                && state.sampledFrame == renderFrame
                && DoorLighting.backend().enabled()
                && state.definition == DoorPreviewState.definitionFor(door)) return state.progress;
        return DoorPreviewState.progressFor(door, partialTick);
    }

    private static void geometry(
            ConfigurableDoorBlockEntity door,
            DoorDefinition def,
            double progress,
            List<Mesh> meshes,
            List<Matrix4f> nodes) {
        var stack = new PoseStack();
        stack.translate(0.5, 0, 0.5);
        ConfigurableDoorRenderer.applyFacing(stack, door.getBlockState());
        ConfigurableDoorRenderer.visitDefinition(
                def,
                progress,
                stack,
                (mesh, pose) -> {
                    meshes.add(mesh);
                    nodes.add(new Matrix4f(pose.last().pose()));
                });
    }

    private static UUID worldPose(ConfigurableDoorBlockEntity door, float partial, Matrix4d root) {
        var pos = door.getBlockPos();
        root.translation(pos.getX(), pos.getY(), pos.getZ());
        return SABLE ? Mounted.worldPose(door, partial, root) : null;
    }

    private static class Mounted {
        static UUID worldPose(ConfigurableDoorBlockEntity door, float partial, Matrix4d root) {
            if (!(dev.ryanhcode.sable.Sable.HELPER.getContaining(
                            door.getLevel(), door.getBlockPos())
                    instanceof dev.ryanhcode.sable.sublevel.ClientSubLevel body)) return null;
            var pose = body.renderPose(partial);
            var pos = door.getBlockPos();
            var point = pose.transformPosition(new Vector3d(pos.getX(), pos.getY(), pos.getZ()));
            root.translation(point).rotate(pose.orientation()).scale(pose.scale());
            return body.getUniqueId();
        }
    }

    private static class CreateMount {
        static boolean valid(net.minecraft.world.entity.Entity entity,ConfigurableDoorBlockEntity door) {
            var body=(com.simibubi.create.content.contraptions.AbstractContraptionEntity)entity;
            var train=body.getContraption();
            return !body.isRemoved() && train!=null && train.getBlockEntityClientSide(door.getBlockPos())==door;
        }
        static UUID pose(net.minecraft.world.entity.Entity entity, ConfigurableDoorBlockEntity door,
                         float partial, Matrix4d root) {
            var body=(com.simibubi.create.content.contraptions.AbstractContraptionEntity)entity;
            var pos=door.getBlockPos();
            root.set(jp.omiyalab.omiyadoors.compat.create.CreateDoorClient.worldFromLocal(body,partial))
                .translate(pos.getX(),pos.getY(),pos.getZ());
            return body.getUUID();
        }
    }

    @SubscribeEvent
    public static void commands(RegisterClientCommandsEvent event) {
        event.getDispatcher()
                .register(
                        Commands.literal("omiyadoors_lighting")
                                .executes(c -> inspect(false))
                                .then(Commands.literal("outline").executes(c -> inspect(true))));
    }

    private static int inspect(boolean export) {
        var mc = Minecraft.getInstance();
        if (mc.player == null
                || mc.level == null
                || !(mc.hitResult instanceof BlockHitResult hit)
                || !(mc.level.getBlockEntity(hit.getBlockPos())
                        instanceof ConfigurableDoorBlockEntity door)) return 0;
        float t = mc.getTimer().getGameTimeDeltaPartialTick(true);
        State state = LOADED.get(door);
        var root = new Matrix4d();
        var body = worldPose(door, t, root);
        List<Mesh> meshes = new ArrayList<>();
        List<Matrix4f> nodes = new ArrayList<>();
        geometry(
                door,
                DoorPreviewState.definitionFor(door),
                DoorPreviewState.progressFor(door, t),
                meshes,
                nodes);
        Set<Material> materials = new LinkedHashSet<>();
        meshes.forEach(m -> m.faces().forEach(f -> materials.add(f.material())));
        boolean registered = state != null && state.id != null;
        int lights = registered ? DoorLighting.backend().lightCount(state.id) : -1;
        String message =
                mc.level.dimension().location()
                        + " "
                        + door.getBlockPos()
                        + " body="
                        + body
                        + " generation="
                        + (registered ? state.id.generation() : "unregistered")
                        + " lights="
                        + (lights < 0 ? "unavailable" : lights)
                        + " nodes="
                        + nodes.size()
                        + " materials="
                        + materials.stream().map(m -> m.color() + " [" + m.mode() + "]").toList();
        if (export) {
            Path path = mc.gameDirectory.toPath().resolve("debug/omiyadoors-outline.obj");
            try {
                Files.createDirectories(path.getParent());
                try (var out = Files.newBufferedWriter(path, StandardCharsets.UTF_8)) {
                    int start = 1;
                    for (int i = 0; i < nodes.size(); i++) {
                        var transform = new Matrix4d(root).mul(new Matrix4d(nodes.get(i)));
                        for (Face face : meshes.get(i).faces()) {
                            out.write("usemtl " + face.material().color() + "\n");
                            for (Vertex v : List.of(face.a(), face.b(), face.c(), face.d())) {
                                var p =
                                        transform.transformPosition(
                                                new Vector3d(v.x(), v.y(), v.z()));
                                out.write(
                                        "v " + p.x + " " + p.y + " " + p.z + "\nvt " + v.u() + " "
                                                + v.v() + "\n");
                            }
                            out.write("f");
                            for (int j = start; j < start + (face.c() == face.d() ? 3 : 4); j++)
                                out.write(" " + j + "/" + j);
                            out.newLine();
                            start += 4;
                        }
                    }
                }
                message += " " + path;
            } catch (java.io.IOException e) {
                message += " " + e.getMessage();
            }
        }
        mc.player.displayClientMessage(Component.literal(message), false);
        return 1;
    }
}
