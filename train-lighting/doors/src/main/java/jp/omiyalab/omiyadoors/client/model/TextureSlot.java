package jp.omiyalab.omiyadoors.client.model;

import com.google.gson.*;

import jp.omiyalab.omiyadoors.animation.ContentHash;
import jp.omiyalab.omiyadoors.client.lighting.DoorLighting.*;

import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;

import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.*;

import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;

final class TextureSlot implements AutoCloseable {
    static final TextureSlot FALLBACK =
            new TextureSlot(
                    new Material(
                            ResourceLocation.withDefaultNamespace("textures/block/iron_block.png"),
                            null,
                            null,
                            AlphaMode.OPAQUE,
                            16,
                            16,
                            null,
                            false),
                    16,
                    16,
                    Set.of(), null);
    final Material material;
    final float width, height;
    private final Set<ResourceLocation> files;
    private final BitSet blendedPixels;
    private final Material cutout;
    private boolean closed;

    private TextureSlot(Material material, float width, float height, Set<ResourceLocation> files, BitSet blendedPixels) {
        this.material = material;
        this.width = width;
        this.height = height;
        this.files = files;
        this.blendedPixels = blendedPixels;
        this.cutout = blendedPixels == null ? material : new Material(material.color(), material.normal(),
                material.specular(), AlphaMode.CUTOUT, material.width(), material.height(), material.alpha(),
                material.clamp(), material.doubleSided());
    }

    static List<TextureSlot> parse(JsonObject root) throws IOException {
        JsonArray textures = root.getAsJsonArray("textures");
        if (textures == null) return List.of();
        if (textures.size() > 512) throw new IOException("More than 512 texture entries");
        Map<String, JsonObject> groups = new HashMap<>();
        if (root.get("texture_groups") instanceof JsonArray gs)
            for (var item : gs) {
                if (item instanceof JsonObject g
                        && g.has("is_material")
                        && g.get("is_material").getAsBoolean()) groups.put(str(g, "uuid"), g);
            }
        List<Entry> bases = new ArrayList<>(), maps = new ArrayList<>();
        for (int i = 0; i < textures.size(); i++) {
            if (!(textures.get(i) instanceof JsonObject obj)) continue;
            String file = str(obj, "name").toLowerCase(Locale.ROOT).replace('\\', '/');
            file = file.substring(file.lastIndexOf('/') + 1).replaceFirst("\\.[^.]+$", "");
            String channel = role(obj, file);
            String stem = file.replaceFirst("_(normal_dx|normal|albedo|basecolor|mer|n|s)$", "");
            Entry entry = new Entry(i, obj, str(obj, "group"), stem, channel);
            (channel.isEmpty() ? bases : maps).add(entry);
        }
        if (bases.size() > 128 || maps.size() > 384)
            throw new IOException(
                    "Material budget exceeded: "
                            + bases.size()
                            + " base textures, "
                            + maps.size()
                            + " maps");
        Map<Entry, Map<String, Entry>> pairs = new HashMap<>();
        for (Entry map : maps) {
            List<Entry> matches =
                    bases.stream()
                            .filter(
                                    base ->
                                            groups.containsKey(map.group)
                                                    && base.group.equals(map.group))
                            .toList();
            if (matches.isEmpty() && !map.stem.isEmpty())
                matches =
                        bases.stream()
                                .filter(
                                        base ->
                                                base.stem.equals(map.stem)
                                                        && (map.group.isEmpty()
                                                                || base.group.isEmpty()
                                                                || map.group.equals(base.group)))
                                .toList();
            if (matches.size() > 1)
                throw new IOException("Ambiguous material for " + str(map.obj, "name"));
            if (matches.size() == 1) {
                var channels =
                        pairs.computeIfAbsent(matches.getFirst(), ignored -> new HashMap<>());
                if (channels.putIfAbsent(map.role, map) != null)
                    throw new IOException("Duplicate " + map.role + " map for " + map.stem);
            }
        }
        List<TextureSlot> slots = new ArrayList<>(Collections.nCopies(textures.size(), FALLBACK));
        Budget budget = new Budget();
        try {
            for (Entry base : bases) {
                var channels = pairs.getOrDefault(base, Map.of());
                TextureSlot slot = load(base, channels, groups.get(base.group), root, budget);
                slots.set(base.index, slot);
                for (Entry map : channels.values()) slots.set(map.index, slot);
            }
            return slots;
        } catch (IOException | RuntimeException e) {
            slots.forEach(TextureSlot::close);
            throw e;
        }
    }

    private record Entry(int index, JsonObject obj, String group, String stem, String role) {}

    private static String role(JsonObject obj, String name) {
        if (name.endsWith("_n")) return "n";
        if (name.endsWith("_s")) return "s";
        String channel = str(obj, "pbr_channel").toLowerCase(Locale.ROOT);
        if (name.endsWith("_normal_dx")
                && (channel.equals("normal") || channel.equals("color") || channel.isEmpty()))
            return "normal_dx";
        if (Set.of("normal", "normal_dx", "mer").contains(channel)) return channel;
        for (String suffix : List.of("normal", "mer"))
            if (name.endsWith("_" + suffix)) return suffix;
        return "";
    }

    private static String str(JsonObject obj, String key) {
        return obj != null && obj.get(key) instanceof JsonPrimitive v ? v.getAsString() : "";
    }

    private static int size(JsonObject obj, String key, int fallback) {
        if (obj != null && obj.get(key) instanceof JsonPrimitive v && v.getAsInt() > 0)
            return v.getAsInt();
        return fallback;
    }

    private static class Budget {
        long remaining = 32L * 1024 * 1024;

        void charge(int w, int h) throws IOException {
            if (w <= 0 || h <= 0 || w > 8192 || h > 8192 || (remaining -= (long) w * h) < 0)
                throw new IOException(
                        "Imported PNG exceeds 8192 px per side or 32 Mi pixels per model");
        }
    }

    private record Image(byte[] png, BufferedImage pixels) {}

    private static Image read(Entry entry, Budget budget) throws IOException {
        if (entry == null) return null;
        String data = str(entry.obj, "source");
        if (data.isEmpty()) data = str(entry.obj, "src");
        if (data.isEmpty()) data = str(entry.obj, "image");
        if (data.isBlank()) return null;
        int comma = data.indexOf("base64,");
        byte[] bytes;
        try {
            bytes =
                    Base64.getDecoder()
                            .decode(
                                    (comma >= 0 ? data.substring(comma + 7) : data)
                                            .replaceAll("\\s", ""));
        } catch (IllegalArgumentException e) {
            throw new IOException("Invalid embedded image: " + str(entry.obj, "name"), e);
        }
        try (var input = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
            var readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext())
                throw new IOException("Unsupported embedded image: " + str(entry.obj, "name"));
            var reader = readers.next();
            try {
                reader.setInput(input, true, true);
                budget.charge(reader.getWidth(0), reader.getHeight(0));
                BufferedImage pixels = reader.read(0);
                return new Image(
                        reader.getFormatName().equalsIgnoreCase("png") ? bytes : png(pixels),
                        pixels);
            } finally {
                reader.dispose();
            }
        }
    }

    private static TextureSlot load(
            Entry base, Map<String, Entry> maps, JsonObject group, JsonObject root, Budget budget)
            throws IOException {
        Image color = read(base, budget);
        if (color == null) return FALLBACK;
        int w = color.pixels.getWidth(), h = color.pixels.getHeight();
        Map<String, byte[]> data = new TreeMap<>();
        data.put("", color.png);
        Image n = read(maps.get("n"), budget), s = read(maps.get("s"), budget);
        if (n != null) data.put("_n", n.png);
        else {
            boolean dx =
                    maps.containsKey("normal_dx")
                            || str(root.getAsJsonObject("meta"), "model_format")
                                    .contains("bedrock");
            Image normal = read(maps.getOrDefault("normal_dx", maps.get("normal")), budget);
            if (normal != null) data.put("_n", convert(normal.pixels, dx ? "dx" : "gl"));
        }
        if (s != null) data.put("_s", s.png);
        else {
            Image mer = read(maps.get("mer"), budget);
            if (mer != null) data.put("_s", convert(mer.pixels, "mer"));
            else if (group != null
                    && group.get("material_config") instanceof JsonObject cfg
                    && cfg.get("mer_value") instanceof JsonArray rgb
                    && rgb.size() >= 3) {
                int m = rgb.get(0).getAsInt() & 255,
                        e = rgb.get(1).getAsInt() & 255,
                        r = rgb.get(2).getAsInt() & 255;
                budget.charge(w, h);
                BufferedImage packed = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
                int[] row = new int[w];
                Arrays.fill(row, packMer(m, e, r));
                for (int y = 0; y < h; y++) packed.setRGB(0, y, w, 1, row, 0, w);
                data.put("_s", png(packed));
            }
        }
        boolean blur = Boolean.parseBoolean(str(base.obj, "blur")),
                clamp = Boolean.parseBoolean(str(base.obj, "clamp"));
        String sampling = "{\"texture\":{\"blur\":" + blur + ",\"clamp\":" + clamp + "}}";
        StringBuilder identity = new StringBuilder(sampling);
        data.forEach(
                (role, bytes) ->
                        identity.append('|')
                                .append(role)
                                .append('=')
                                .append(ContentHash.of(bytes)));
        String stem =
                (base.stem.endsWith("_glazing") ? "textures/imported/glazing/" : "textures/imported/")
                        + ContentHash.of(identity.toString().getBytes(StandardCharsets.UTF_8));
        Map<ResourceLocation, byte[]> resources = new HashMap<>();
        data.forEach(
                (role, bytes) -> {
                    resources.put(id(stem + role + ".png"), bytes);
                    if (blur || clamp)
                        resources.put(
                                id(stem + role + ".png.mcmeta"),
                                sampling.getBytes(StandardCharsets.UTF_8));
                });
        byte[] alpha = null;
        BitSet blendedPixels = null;
        AlphaMode mode = AlphaMode.OPAQUE;
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w; x++) {
                int a = color.pixels.getRGB(x, y) >>> 24;
                if (a == 255) continue;
                if (alpha == null) {
                    alpha = new byte[w * h];
                    Arrays.fill(alpha, (byte) 255);
                }
                alpha[y * w + x] = (byte) a;
                if (a > 0) {
                    mode = AlphaMode.TRANSLUCENT;
                    if (!blur) {
                        if (blendedPixels == null) blendedPixels = new BitSet();
                        blendedPixels.set(y * w + x);
                    }
                }
                else if (mode == AlphaMode.OPAQUE) mode = AlphaMode.CUTOUT;
            }
        ResourceLocation albedo = id(stem + ".png");
        Material material =
                new Material(
                        albedo,
                        data.containsKey("_n") ? id(stem + "_n.png") : null,
                        data.containsKey("_s") ? id(stem + "_s.png") : null,
                        mode,
                        w,
                        h,
                        alpha == null ? null : ByteBuffer.wrap(alpha),
                        clamp,
                        "double".equals(str(base.obj, "render_sides")));
        JsonObject resolution = root.getAsJsonObject("resolution");
        var slot =
                new TextureSlot(
                        material,
                        size(base.obj, "uv_width", size(resolution, "width", w)),
                        size(base.obj, "uv_height", size(resolution, "height", h)),
                        Set.copyOf(resources.keySet()), blendedPixels);
        DoorMaterialPack.retain(albedo, resources);
        return slot;
    }

    private static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath("omiyadoors", path);
    }

    static int packMer(int metal, int emission, int roughness) {
        return Math.round(emission * 254f / 255f) << 24
                | (255 - roughness) << 16
                | (metal >= 128 ? 255 : 10) << 8;
    }

    private static byte[] convert(BufferedImage source, String role) throws IOException {
        BufferedImage out =
                new BufferedImage(
                        source.getWidth(), source.getHeight(), BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < out.getHeight(); y++)
            for (int x = 0; x < out.getWidth(); x++) {
                int p = source.getRGB(x, y), r = p >> 16 & 255, g = p >> 8 & 255;
                out.setRGB(
                        x,
                        y,
                        role.equals("mer")
                                ? packMer(r, g, p & 255)
                                : 0xff0000ff | r << 16 | (role.equals("dx") ? g : 255 - g) << 8);
            }
        return png(out);
    }

    private static byte[] png(BufferedImage image) throws IOException {
        var out = new ByteArrayOutputStream();
        ImageIO.write(image, "png", out);
        return out.toByteArray();
    }

    static RenderType buffer(Material m) {
        return switch (m.mode()) {
            case OPAQUE -> m.doubleSided() ? RenderType.entityCutoutNoCull(m.color()) : RenderType.entitySolid(m.color());
            case CUTOUT -> RenderType.entityCutoutNoCull(m.color());
            case TRANSLUCENT -> m.doubleSided() ? RenderType.entityTranslucent(m.color()) : RenderType.itemEntityTranslucentCull(m.color());
        };
    }

    // Keep cutout decals on a mixed atlas out of the glass depth layer. The UV bounds are
    // conservative for triangles. Repeating UVs and filtered textures keep their atlas mode.
    Face face(Vertex a, Vertex b, Vertex c, Vertex d, float[] normal) {
        Material surface = material;
        if (blendedPixels != null) {
            float minU = Math.min(Math.min(a.u(), b.u()), Math.min(c.u(), d.u()));
            float maxU = Math.max(Math.max(a.u(), b.u()), Math.max(c.u(), d.u()));
            float minV = Math.min(Math.min(a.v(), b.v()), Math.min(c.v(), d.v()));
            float maxV = Math.max(Math.max(a.v(), b.v()), Math.max(c.v(), d.v()));
            if (minU >= 0 && maxU < 1 && minV >= 0 && maxV < 1 &&
                !hasBlendedPixel((int)(minU * material.width()), (int)(maxU * material.width()),
                                 (int)(minV * material.height()), (int)(maxV * material.height()))) surface = cutout;
        }
        return new Face(surface, a, b, c, d, normal[0], normal[1], normal[2]);
    }

    private boolean hasBlendedPixel(int left, int right, int top, int bottom) {
        int stride = material.width();
        int end = bottom * stride + right;
        for (int y = top; y <= bottom; y++) {
            int hit = blendedPixels.nextSetBit(y * stride + left);
            if (hit < 0 || hit > end) return false;
            if (hit <= y * stride + right) return true;
            // Rows without any set bits can be skipped in one step.
            y = Math.max(y, hit / stride - 1);
        }
        return false;
    }

    @Override
    public void close() {
        if (!closed && !files.isEmpty()) DoorMaterialPack.release(material.color(), files);
        closed = true;
    }
}
