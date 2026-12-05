package moe.plushie.armourers_workshop.core.skin.serializer.importer.blockbench;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/** Converts authoring maps once at import; the existing skin format stores LabPBR variants. */
public final class BlockBenchPbrImporter {

    private BlockBenchPbrImporter() { }

    public static void prepare(JsonObject model) throws IOException {
        if (!model.has("textures") || !model.get("textures").isJsonArray()) return;
        JsonArray textures = model.getAsJsonArray("textures");
        List<JsonObject> inputs = new ArrayList<>();
        for (JsonElement element : textures) {
            if (element.isJsonObject()) inputs.add(element.getAsJsonObject());
        }
        Map<String, JsonObject> materials = new HashMap<>();
        if (model.has("texture_groups") && model.get("texture_groups").isJsonArray()) {
            for (JsonElement element : model.getAsJsonArray("texture_groups")) {
                if (!element.isJsonObject()) continue;
                JsonObject group = element.getAsJsonObject();
                if (group.has("is_material") && group.get("is_material").getAsBoolean()) {
                    materials.put(text(group, "uuid"), group);
                }
            }
        }
        String format = model.has("meta") && model.get("meta").isJsonObject()
                ? text(model.getAsJsonObject("meta"), "model_format") : "";
        for (JsonObject base : inputs) {
            if (!role(base).isEmpty() || !text(base, "aw_pbr_parent").isEmpty()) continue;
            String groupId = text(base, "group");
            JsonObject group = materials.get(groupId);
            Map<String, JsonObject> maps = new LinkedHashMap<>();
            for (JsonObject candidate : inputs) {
                if (candidate == base) continue;
                String role = role(candidate);
                if (role.isEmpty()) continue;
                boolean sameMaterial = group != null && groupId.equals(text(candidate, "group"));
                boolean sameName = stem(base).equals(stem(candidate));
                if (!sameMaterial && !sameName) continue;
                if (!text(candidate, "aw_pbr_parent").isEmpty()) continue;
                if (maps.putIfAbsent(role, candidate) != null) {
                    throw new IOException("PBR: duplicate " + role + " map for " + text(base, "name"));
                }
            }
            if (maps.isEmpty() && group == null) continue;
            if (group == null && maps.keySet().stream().allMatch(key -> key.startsWith("lab_"))) continue;
            if (group != null) {
                long baseCount = inputs.stream().filter(t -> groupId.equals(text(t, "group")) && role(t).isEmpty()).count();
                if (baseCount > 1) throw new IOException("PBR: material group must have one base-color texture: " + text(group, "name"));
            }
            BufferedImage albedo = decode(base);
            int width = albedo.getWidth(), height = albedo.getHeight();
            JsonObject config = group != null && group.has("material_config") && group.get("material_config").isJsonObject()
                    ? group.getAsJsonObject("material_config") : new JsonObject();
            int defaultMetal = component(config, "mer_value", 0, 0);
            int defaultEmission = component(config, "mer_value", 1, 0);
            int defaultRoughness = component(config, "mer_value", 2, 255);

            // Explicit LabPBR maps are already packed. Never reinterpret their channels.
            if (maps.containsKey("lab_normal")) {
                attach(textures, base, decode(maps.get("lab_normal")), "normal", "n");
            } else if (maps.containsKey("normal") || maps.containsKey("normal_dx")) {
                boolean directX = maps.containsKey("normal_dx") || format.contains("bedrock");
                BufferedImage normal = decode(maps.get(maps.containsKey("normal_dx") ? "normal_dx" : "normal"));
                BufferedImage packed = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
                for (int y = 0; y < height; ++y) {
                    for (int x = 0; x < width; ++x) {
                        int pixel = sample(normal, x, y, width, height);
                        int red = pixel >>> 16 & 255;
                        int green = pixel >>> 8 & 255;
                        // LabPBR uses DirectX Y-, B=unoccluded, A=no height displacement.
                        packed.setRGB(x, y, 0xff0000ff | red << 16 | (directX ? green : 255 - green) << 8);
                    }
                }
                attach(textures, base, packed, "normal", "n");
            }
            if (maps.containsKey("lab_specular")) {
                attach(textures, base, decode(maps.get("lab_specular")), "specular", "s");
            } else if (maps.containsKey("metallic") || maps.containsKey("roughness") || maps.containsKey("mer") || group != null) {
                BufferedImage metal = decodeOptional(maps.get("metallic"));
                BufferedImage rough = decodeOptional(maps.get("roughness"));
                BufferedImage mer = decodeOptional(maps.get("mer"));
                BufferedImage packed = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
                for (int y = 0; y < height; ++y) {
                    for (int x = 0; x < width; ++x) {
                        int merPixel = mer == null ? defaultMetal << 16 | defaultEmission << 8 | defaultRoughness
                                : sample(mer, x, y, width, height);
                        int metallic = metal == null ? merPixel >>> 16 & 255 : sample(metal, x, y, width, height) >>> 16 & 255;
                        int roughness = rough == null ? merPixel & 255 : sample(rough, x, y, width, height) >>> 16 & 255;
                        int emission = Math.round((merPixel >>> 8 & 255) * (254f / 255f));
                        // Perceptual roughness -> smoothness; 255 selects albedo-tinted metal.
                        // LabPBR has no continuous metallic channel: threshold at 0.5.
                        int f0 = metallic >= 128 ? 255 : 10;
                        // LabPBR _s: R=smoothness, G=reflectance/metal, B=emission.
                        packed.setRGB(x, y, 0xff000000 | (255 - roughness) << 16 | f0 << 8 | emission);
                    }
                }
                attach(textures, base, packed, "specular", "s");
            }
        }
    }

    private static void attach(JsonArray textures, JsonObject base, BufferedImage image, String type, String suffix) throws IOException {
        JsonObject texture = base.deepCopy();
        String parent = text(base, "uuid");
        if (parent.isEmpty()) throw new IOException("PBR: base texture has no UUID: " + text(base, "name"));
        texture.addProperty("uuid", UUID.randomUUID().toString());
        texture.addProperty("name", "aw_pbr_" + parent + "_" + suffix + ".png");
        texture.addProperty("aw_pbr_parent", parent);
        texture.addProperty("aw_pbr_type", type);
        texture.addProperty("width", image.getWidth());
        texture.addProperty("height", image.getHeight());
        // Copy UV/frame metadata from the base, preserving alignment of animated materials.
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        ImageIO.write(image, "png", bytes);
        texture.addProperty("source", "data:image/png;base64," + Base64.getEncoder().encodeToString(bytes.toByteArray()));
        textures.add(texture);
    }

    private static BufferedImage decodeOptional(JsonObject texture) throws IOException {
        return texture == null ? null : decode(texture);
    }

    private static BufferedImage decode(JsonObject texture) throws IOException {
        String source = text(texture, "source");
        int start = source.indexOf(";base64,");
        if (start < 0) throw new IOException("PBR: embed the texture in the bbmodel: " + text(texture, "name"));
        try {
            byte[] bytes = Base64.getDecoder().decode(source.substring(start + 8));
            BufferedImage image = ImageIO.read(new ByteArrayInputStream(bytes));
            if (image == null) throw new IOException("PBR: unsupported image: " + text(texture, "name"));
            return image;
        } catch (IllegalArgumentException exception) {
            throw new IOException("PBR: invalid embedded image: " + text(texture, "name"), exception);
        }
    }

    private static int sample(BufferedImage image, int x, int y, int width, int height) {
        return image.getRGB((int) ((long) x * image.getWidth() / width), (int) ((long) y * image.getHeight() / height));
    }

    private static int component(JsonObject object, String name, int index, int fallback) {
        if (!object.has(name) || !object.get(name).isJsonArray()) return fallback;
        JsonArray values = object.getAsJsonArray(name);
        return values.size() > index ? Math.max(0, Math.min(255, values.get(index).getAsInt())) : fallback;
    }

    private static String text(JsonObject object, String name) {
        JsonElement value = object.get(name);
        return value != null && value.isJsonPrimitive() ? value.getAsString() : "";
    }

    private static String filename(JsonObject texture) {
        return text(texture, "name").replace('\\', '/').toLowerCase(Locale.ROOT).replaceAll("\\.[^.]+$", "");
    }

    private static String stem(JsonObject texture) {
        return filename(texture).replaceFirst("_(normal_dx|normal|metallic|metalness|roughness|albedo|basecolor|mer|n|s)$", "");
    }

    private static String role(JsonObject texture) {
        String name = filename(texture);
        if (name.endsWith("_n")) return "lab_normal";
        if (name.endsWith("_s")) return "lab_specular";
        if (name.endsWith("_normal_dx")) return "normal_dx";
        if (name.endsWith("_normal")) return "normal";
        if (name.endsWith("_metallic") || name.endsWith("_metalness")) return "metallic";
        if (name.endsWith("_roughness")) return "roughness";
        if (name.endsWith("_mer")) return "mer";
        return switch (text(texture, "pbr_channel")) {
            case "normal", "normal_dx", "metallic", "roughness", "mer" -> text(texture, "pbr_channel");
            case "height" -> "height";
            default -> "";
        };
    }
}
