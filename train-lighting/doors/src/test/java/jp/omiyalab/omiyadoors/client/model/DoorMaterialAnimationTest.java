package jp.omiyalab.omiyadoors.client.model;

import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.*;
import com.mojang.blaze3d.vertex.PoseStack;

import jp.omiyalab.omiyadoors.animation.*;
import jp.omiyalab.omiyadoors.client.lighting.DoorLighting.*;
import jp.omiyalab.omiyadoors.client.render.ConfigurableDoorRenderer;

import net.minecraft.resources.ResourceLocation;

import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import java.awt.image.BufferedImage;
import java.io.*;
import java.util.*;

import javax.imageio.ImageIO;

class DoorMaterialAnimationTest {
    private static String png(int... pixels) throws IOException {
        var image = new BufferedImage(pixels.length, 1, BufferedImage.TYPE_INT_ARGB);
        image.setRGB(0, 0, pixels.length, 1, pixels, 0, pixels.length);
        var out = new ByteArrayOutputStream();
        ImageIO.write(image, "png", out);
        return "data:image/png;base64," + Base64.getEncoder().encodeToString(out.toByteArray());
    }

    private static JsonObject texture(String name, String role, String data) {
        var t = new JsonObject();
        t.addProperty("name", name);
        t.addProperty("pbr_channel", role);
        t.addProperty("source", data);
        return t;
    }

    private static JsonObject root(JsonObject... textures) {
        var root = new JsonObject();
        var array = new JsonArray();
        for (var t : textures) array.add(t);
        root.add("textures", array);
        return root;
    }

    private static byte[] bytes(ResourceLocation id) throws IOException {
        return DoorMaterialPack.bytes(id).get().readAllBytes();
    }

    private static int pixel(ResourceLocation id) throws IOException {
        return ImageIO.read(new ByteArrayInputStream(bytes(id))).getRGB(0, 0);
    }

    @Test
    void opposingNormalsAndMerSurviveSharingAndPreviewRelease() throws Exception {
        var base = texture("plate", "color", png(0xff998877, 0x00998877, 0x80998877));
        var mer = texture("plate_mer", "mer", png(0xff8000ab));
        var map = texture("plate_normal", "normal", png(0xff4078fe));
        var set = root(mer, base, map);
        var a = TextureSlot.parse(set);
        var copy = TextureSlot.parse(set);
        map.addProperty("source", png(0xffbf87fe));
        var b = TextureSlot.parse(set);
        try {
            assertSame(a.get(0), a.get(1));
            assertSame(a.get(1), a.get(2));
            var mat = a.get(1).material;
            assertEquals(mat.color(), copy.get(1).material.color());
            assertNotEquals(mat.color(), b.get(1).material.color());
            assertEquals(0xff4087ff, pixel(mat.normal()));
            assertEquals(0x0054ff00, pixel(mat.specular()));
            assertEquals(0xfeff0a00, TextureSlot.packMer(127, 255, 0));
            assertEquals(AlphaMode.TRANSLUCENT, mat.mode());
            assertEquals(0, mat.opacity(.5f, 0));
            assertEquals(128, mat.opacity(-.1f, 0));
            a.forEach(TextureSlot::close);
            assertNotNull(DoorMaterialPack.bytes(mat.normal()));
            copy.forEach(TextureSlot::close);
            assertNull(DoorMaterialPack.bytes(mat.color()));
            assertNotNull(DoorMaterialPack.bytes(b.get(1).material.normal()));
        } finally {
            a.forEach(TextureSlot::close);
            copy.forEach(TextureSlot::close);
            b.forEach(TextureSlot::close);
        }
    }

    @Test
    void fritAndTintOnTheSameAtlasUseTheirOwnPasses() throws Exception {
        var slot = TextureSlot.parse(root(texture("windows", "color", png(0, -1, 0x68547b86, -1)))).getFirst();
        try {
            var a = new Vertex(0, 0, 0, .05f, .5f);
            var b = new Vertex(0, 1, 0, .45f, .5f);
            var c = new Vertex(1, 1, 0, .65f, .5f);
            float[] normal = {0, 0, 1};
            var frit = slot.face(a,b,b,a,normal).material();
            assertEquals(AlphaMode.CUTOUT, frit.mode());
            assertEquals(0, frit.opacity(.05f,.5f));
            assertEquals(255, frit.opacity(.45f,.5f));
            var glass = slot.face(a,b,c,c,normal).material();
            assertEquals(AlphaMode.TRANSLUCENT, glass.mode());
            assertEquals(104, glass.opacity(.65f,.5f));
        } finally {
            slot.close();
        }
    }

    @Test
    void explicitDoubleSidedGlassKeepsItsOwnDrawStateWhenSharingTextures() throws Exception {
        var glass = texture("pane", "color", png(0x88668899));
        var inside = glass.deepCopy();
        inside.addProperty("render_sides", "double");
        var slots = TextureSlot.parse(root(glass, inside));
        try {
            var outside = slots.get(0).material;
            var both = slots.get(1).material;
            assertEquals(outside.color(), both.color());
            assertEquals(AlphaMode.TRANSLUCENT, both.mode());
            assertFalse(outside.doubleSided());
            assertTrue(both.doubleSided());
        } finally {
            slots.forEach(TextureSlot::close);
        }
    }

    @Test
    void lastOriginalIndexNativeMapsAndOnePixelCutout() throws Exception {
        int[] px = new int[256];
        Arrays.fill(px, -1);
        px[111] = 0;
        var set = root();
        var array = set.getAsJsonArray("textures");
        for (int i = 0; i < 77; i++) array.add(texture("base" + i, "color", ""));
        byte[] normal = Base64.getDecoder().decode(png(0x87654321).split(",")[1]);
        array.add(texture("door_n.png", "color", Base64.getEncoder().encodeToString(normal)));
        array.add(texture("door_s.png", "color", png(0x00010f56)));
        array.add(texture("door", "color", png(px)));
        var slots = TextureSlot.parse(set);
        try {
            assertEquals(80, slots.size());
            var mat = slots.get(79).material;
            assertEquals(AlphaMode.CUTOUT, mat.mode());
            assertEquals(0, mat.opacity(111.2f / 256, 0));
            assertArrayEquals(normal, bytes(mat.normal()));
            assertEquals(0x00010f56, pixel(mat.specular()));
        } finally {
            slots.forEach(TextureSlot::close);
        }
    }

    @Test
    void explicitGroupsPreventCrossPairingAndEnforceBudgetBeforeDecode() throws Exception {
        var base = texture("same", "color", png(-1));
        var n = texture("other", "normal", png(0xff123456));
        var decoy = texture("other", "color", png(-1));
        base.addProperty("group", "g");
        n.addProperty("group", "g");
        var r = root(decoy, n, base);
        r.add("texture_groups", JsonParser.parseString("[{\"uuid\":\"g\",\"is_material\":true}]"));
        var slots = TextureSlot.parse(r);
        try {
            assertNull(slots.get(0).material.normal());
            assertSame(slots.get(2), slots.get(1));
        } finally {
            slots.forEach(TextureSlot::close);
        }
        var invalid = new JsonArray();
        for (int i = 0; i < 129; i++) invalid.add(base);
        r.add("textures", invalid);
        assertThrows(IOException.class, () -> TextureSlot.parse(r));
        var out = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(8193, 1, BufferedImage.TYPE_INT_RGB), "png", out);
        assertThrows(
                IOException.class,
                () ->
                        TextureSlot.parse(
                                root(
                                        texture(
                                                "a",
                                                "color",
                                                Base64.getEncoder()
                                                        .encodeToString(out.toByteArray())))));
    }

    private static final String MODEL =
            """
{"elements":[{"uuid":"panel","from":[0,0,0],"to":[16,16,1],"faces":{"north":{"uv":[16,0,0,16],"texture":0}}}],
"outliner":[{"uuid":"leaf","name":"Leaf","origin":[0,0,0],"children":["panel"]}],
"animations":[{"uuid":"open","name":"Open","length":1,"animators":{"leaf":{"type":"bone","keyframes":[
{"channel":"position","time":0,"data_points":[{"x":"0"}],"interpolation":"linear"},
{"channel":"position","time":1,"data_points":[{"x":"16"}],"interpolation":"linear"},
{"channel":"scale","time":0,"data_points":[{"x":1,"y":1,"z":1}],"interpolation":"step"},
{"channel":"scale","time":1,"data_points":[{"x":2,"y":1,"z":1}]}
]}}}]}
""";

    @Test
    void nestedGroupsPlaceLocalMeshVerticesAndAbsoluteCubeBoundsAroundTheirAuthoredPivots() throws Exception {
        String model = """
                {"elements":[
                  {"type":"mesh","uuid":"skin","origin":[32,0,-100],"rotation":[0,0,90],
                   "vertices":{"a":[4,0,0],"b":[4,4,0],"c":[0,0,0]},
                   "faces":{"f":{"vertices":["a","b","c"],"texture":0}}},
                  {"type":"mesh","uuid":"badge","origin":[32,8,-101],
                   "vertices":{"a":[4,0,0],"b":[4,4,0],"c":[0,0,0]},
                   "faces":{"f":{"vertices":["a","b","c"],"texture":0}}},
                  {"type":"cube","uuid":"mount","from":[12,0,-100],"to":[16,4,-99],"origin":[16,0,-100],
                   "faces":{"north":{"texture":0}}}],
                 "groups":[{"uuid":"unit","name":"Unit","origin":[4,0,-96]},
                           {"uuid":"hinge","name":"Hinge","origin":[16,0,-100]}],
                 "outliner":[{"uuid":"unit","children":[{"uuid":"hinge","children":["skin","badge"]},"mount"]}],
                 "animations":[{"uuid":"swing","length":1,"animators":{
                   "unit":{"keyframes":[{"channel":"position","time":0,"data_points":[{"y":0}]},
                                        {"channel":"position","time":1,"data_points":[{"y":16}]}]},
                   "hinge":{"keyframes":[{"channel":"rotation","time":0,"data_points":[{"z":0}]},
                                         {"channel":"rotation","time":1,"data_points":[{"z":90}]}]}}}]}
                """;
        try (var parsed = BbModelDefinition.parse(model)) {
            var clip = parsed.animation("swing");
            assertNotNull(clip);
            for (var selected : Arrays.asList(null, clip)) {
                for (int progress : new int[]{0, 1, 0}) {
                    List<Vector3f> positions = new ArrayList<>();
                    parsed.visitTree(new PoseStack(), List.of(), progress, selected, null, (mesh, pose) -> {
                        var v = mesh.faces().getFirst().a();
                        positions.add(pose.last().pose().transformPosition(new Vector3f(v.x(), v.y(), v.z())));
                    });
                    boolean opened = selected != null && progress == 1;
                    assertEquals(3, positions.size());
                    assertTrue(positions.get(0).equals(opened ? new Vector3f(12,32,-100) : new Vector3f(32,4,-100), 1e-4f));
                    assertTrue(positions.get(1).equals(opened ? new Vector3f(8,36,-101) : new Vector3f(36,8,-101), 1e-4f));
                    assertTrue(positions.get(2).equals(new Vector3f(16, opened ? 20 : 4, -100), 1e-4f));
                }
            }
        }
    }

    @Test
    void nativeClipDrivesSameMainAndAttachedGeometryAtAllThreeDoorPositions() throws Exception {
        var model = ModelPayload.compress(MODEL);
        var part =
                new DoorPart("attachment", "leaf", -1, DoorVec3.ZERO, List.of(), "handle", model);
        var def =
                new DoorDefinition(
                        "door",
                        model,
                        20,
                        ActivationMode.BOTH,
                        false,
                        BezierCurve.DEFAULT,
                        List.of(part),
                        DoorSound.VANILLA,
                        DoorSound.VANILLA,
                        "",
                        "open");
        assertEquals("open", DoorDefinition.load(def.save()).animationClip());
        assertEquals(
                "open",
                DoorAssets.hydrate(DoorDefinition.load(def.saveCompact()), hash -> model)
                        .animationClip());
        assertTrue(DoorDefinition.DEFAULT.animationClip().isEmpty());
        for (double progress : new double[] {0, .5, 1, .5, 0}) {
            List<Matrix4f> poses = new ArrayList<>();
            List<Mesh> meshes = new ArrayList<>();
            ConfigurableDoorRenderer.visitDefinition(
                    def,
                    progress,
                    new PoseStack(),
                    (m, p) -> {
                        meshes.add(m);
                        poses.add(new Matrix4f(p.last().pose()));
                    });
            assertEquals(2, meshes.size());
            assertSame(meshes.get(0), meshes.get(1));
            assertEquals(
                    1, meshes.get(0).faces().size()); // deliberately absent cube faces stay open
            assertEquals(1, meshes.get(0).faces().getFirst().a().u());
            for (var pose : poses) {
                assertEquals(progress, pose.m30(), 1e-5);
                assertEquals(progress == 1 ? 2 : 1, pose.m00(), 1e-5);
            }
        }
    }

    @Test
    void invalidExpressionDoesNotBreakManualPlaybackAndBezierUsesTimeHandles() throws Exception {
        try (var m = BbModelDefinition.parse(MODEL.replace("\"16\"", "\"query.anim_time\""))) {
            assertFalse(m.animations().getFirst().unsupported().isEmpty());
            assertNull(m.animation("open"));
        }
        var bezier =
                MODEL.replace(
                        "\"interpolation\":\"linear\"",
                        "\"interpolation\":\"bezier\",\"bezier_right_time\":[0.333333,0,0],\"bezier_left_time\":[-0.333333,0,0]");
        try (var m = BbModelDefinition.parse(bezier)) {
            assertEquals(2.5, m.animation("open").sample("leaf", .25).position().x, 1e-3);
        }
    }

    @Test
    void groupTransformRotatesMotionAroundModelOriginAndPersistsOnAttachments() throws Exception {
        var bytes = ModelPayload.compress(MODEL);
        var attached = new DoorPart("handle", "leaf", -1, DoorVec3.ZERO, List.of(), "extra", bytes);
        var offset = new DoorVec3(16, 8, -4);
        var rotation = new DoorVec3(0, 90, 0);
        var source =
                new DoorDefinition(
                        "door",
                        bytes,
                        20,
                        ActivationMode.BOTH,
                        false,
                        BezierCurve.DEFAULT,
                        List.of(attached),
                        DoorSound.VANILLA,
                        DoorSound.VANILLA,
                        "",
                        "open",
                        offset,
                        rotation);
        var def = DoorAssets.hydrate(DoorDefinition.load(source.saveCompact()), hash -> bytes);
        assertEquals(offset, def.modelOffset());
        assertEquals(rotation, DoorDefinition.load(source.save()).modelRotation());
        assertEquals(
                DoorVec3.ZERO, DoorDefinition.load(DoorDefinition.DEFAULT.save()).modelOffset());
        for (double t : new double[] {0, .5, 1}) {
            var stack = new PoseStack();
            List<Vector3f> origins = new ArrayList<>();
            ConfigurableDoorRenderer.visitDefinition(
                    def,
                    t,
                    stack,
                    (mesh, pose) ->
                            origins.add(pose.last().pose().transformPosition(new Vector3f())));
            assertEquals(2, origins.size());
            for (var origin : origins) {
                assertEquals(1, origin.x, 1e-5);
                assertEquals(.5, origin.y, 1e-5);
                assertEquals(-.25 - t, origin.z, 1e-5);
            }
            assertEquals(new Matrix4f(), stack.last().pose());
        }
    }
}
