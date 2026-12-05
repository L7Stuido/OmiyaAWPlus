package jp.omiyalab.omiyaaw.model;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import jp.omiyalab.omiyaaw.animation.DoorPart;
import jp.omiyalab.omiyaaw.animation.DoorTransforms;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.FastColor;
import net.minecraft.util.Mth;
import org.joml.Vector3f;

/**
 * Immutable, client-side representation of a Blockbench generic model.
 *
 * <p>The parser intentionally accepts the two formats emitted by recent
 * Blockbench versions: cubes in {@code elements[].faces} and polygon meshes in
 * {@code elements[].vertices/faces}.  Outliner references may be names, UUIDs,
 * numeric indexes, or a mixture of those forms.</p>
 */
public final class BbModelDefinition implements AutoCloseable {
    public static final int MAX_ELEMENTS = 4096;
    public static final int MAX_GROUP_DEPTH = 64;
    public static final int MAX_MESH_VERTICES = 8192;
    public static final int MAX_MESH_FACES = 8192;
    public static final int MAX_FACE_VERTICES = 64;

    private static final float PIXEL = 1.0F / 16.0F;
    private static final float COORDINATE_LIMIT = 1_000_000.0F;
    private static final ResourceLocation FALLBACK_TEXTURE =
        ResourceLocation.withDefaultNamespace("textures/block/iron_block.png");

    private final List<Element> elements;
    private final List<Node> roots;
    private final Map<String, Node> aliases;
    private final List<TextureSlot> textures;
    private final String format;

    private BbModelDefinition(List<Element> elements, List<Node> roots,
                              Map<String, Node> aliases, List<TextureSlot> textures, String format) {
        this.elements = List.copyOf(elements);
        this.roots = List.copyOf(roots);
        this.aliases = Map.copyOf(aliases);
        this.textures = List.copyOf(textures);
        this.format = format == null ? "" : format;
    }

    /** Parse a JSON document that has already passed the transport size check. */
    public static BbModelDefinition parse(String json) throws IOException {
        if (json == null || json.isBlank()) throw new IOException("empty bbmodel document");
        final JsonElement parsed;
        try {
            parsed = JsonParser.parseString(json);
        } catch (RuntimeException exception) {
            throw new IOException("invalid bbmodel JSON", exception);
        }
        if (!parsed.isJsonObject()) throw new IOException("bbmodel root must be an object");
        return parse(parsed.getAsJsonObject());
    }

    /** Parse a Gson object; exposed for small headless parser tests. */
    public static BbModelDefinition parse(JsonObject root) throws IOException {
        Objects.requireNonNull(root, "root");
        JsonArray rawElements = array(root, "elements");
        if (rawElements != null && rawElements.size() > MAX_ELEMENTS) {
            throw new IOException("bbmodel has too many elements");
        }

        List<Element> elements = new ArrayList<>();
        Map<String, Node> aliases = new LinkedHashMap<>();
        if (rawElements != null) {
            for (int i = 0; i < rawElements.size() && elements.size() < MAX_ELEMENTS; i++) {
                JsonElement raw = rawElements.get(i);
                if (!raw.isJsonObject()) continue;
                Element element = Element.parse(raw.getAsJsonObject(), i);
                int index = elements.size();
                elements.add(element);
                // Numeric indexes are used by a few old Generic exports.
                putAlias(aliases, Integer.toString(i), new ElementNode(element));
                putAlias(aliases, Integer.toString(index), new ElementNode(element));
                putAlias(aliases, element.uuid, new ElementNode(element));
                putAlias(aliases, element.id, new ElementNode(element));
                putAlias(aliases, element.name, new ElementNode(element));
            }
        }

        List<TextureSlot> textures = parseTextures(root.getAsJsonArray("textures"));
        boolean[] referenced = new boolean[elements.size()];
        List<Node> roots = new ArrayList<>();
        JsonArray rawOutliner = array(root, "outliner");
        JsonArray rawGroups = array(root, "groups");
        Map<String, JsonObject> groupCatalog = catalogGroups(rawGroups);
        if (rawOutliner != null) {
            for (JsonElement child : rawOutliner) {
                Node node = parseOutlinerNode(child, elements, aliases, referenced, groupCatalog, 0);
                if (node != null) roots.add(node);
            }
        } else if (rawGroups != null) {
            for (JsonElement child : rawGroups) {
                Node node = parseOutlinerNode(child, elements, aliases, referenced, groupCatalog, 0);
                if (node != null) roots.add(node);
            }
        }
        // Files without an outliner, and elements omitted from a malformed
        // outliner, still need a visible representation.
        for (int i = 0; i < elements.size(); i++) {
            if (!referenced[i]) roots.add(new ElementNode(elements.get(i)));
        }

        GroupNode rootNode = new GroupNode("root", "root", new float[] {0, 0, 0},
            new float[] {0, 0, 0}, true, roots);
        // "root" is a reserved synthetic alias for the complete model.  A
        // user group with the same display name must not shadow it.
        aliases.put("root", rootNode);
        // Rebuild aliases with the actual group nodes.  Group aliases cannot be
        // known until the recursive outliner has been read.
        for (Node node : roots) collectAliases(node, aliases);
        localizeTree(roots, new float[] {0, 0, 0});
        return new BbModelDefinition(elements, roots, aliases, textures, readFormat(root));
    }

    public String format() {
        return format;
    }

    /** AW java_block models are authored 0-16 around (8,8,8). */
    public boolean javaBlock() {
        return "java_block".equals(format);
    }

    /** Returns true when an alias resolves to a group or element. */
    public boolean hasAlias(String alias) {
        return resolve(alias) != null;
    }

    /** Returns a stable list of group names, useful for editor auto-completion. */
    public List<String> groupNames() {
        List<String> names = new ArrayList<>();
        for (Node node : roots) collectGroupNames(node, names);
        return List.copyOf(names);
    }

    /** Render the complete model in local block coordinates. */
    public void render(PoseStack poseStack, MultiBufferSource buffers, int light, int overlay) {
        renderAnimated(poseStack, buffers, light, overlay, List.of(), 0.0D);
    }

    /**
     * Render the outliner tree with door-part poses applied in pixel space.
     * A part whose {@code modelGroup} matches a group name/uuid drives that
     * group's transform; unmatched groups keep their Blockbench origin.
     */
    public void renderAnimated(PoseStack poseStack, MultiBufferSource buffers, int light, int overlay,
                               List<DoorPart> parts, double progress) {
        poseStack.pushPose();
        // Armourers BlockBenchExporter: S(-1,-1,1) then T(-8,-8,-8) for java_block.
        // Combined with SkinnableBlockRenderer S(-1/16) this is T(0.5)*((v-offset)/16).
        poseStack.scale(-PIXEL, -PIXEL, PIXEL);
        if (javaBlock()) poseStack.translate(-8.0F, -8.0F, -8.0F);
        renderTree(poseStack, buffers, light, overlay, parts, progress);
        poseStack.popPose();
    }

    /** Pixel-space tree without the 1/16 scale. Used when a parent already scaled. */
    public void renderTree(PoseStack poseStack, MultiBufferSource buffers, int light, int overlay,
                           List<DoorPart> parts, double progress) {
        Map<String, DoorPart> byAlias = partLookup(parts);
        for (Node root : roots) {
            renderAnimatedNode(root, poseStack, buffers, light, overlay, 0, byAlias, progress);
        }
    }

    private static Map<String, DoorPart> partLookup(List<DoorPart> parts) {
        Map<String, DoorPart> lookup = new LinkedHashMap<>();
        if (parts == null) return lookup;
        for (DoorPart part : parts) {
            if (part == null) continue;
            lookup.putIfAbsent(part.modelGroup(), part);
            lookup.putIfAbsent(part.name(), part);
        }
        return lookup;
    }

    private void renderAnimatedNode(Node node, PoseStack poseStack, MultiBufferSource buffers,
                                    int light, int overlay, int depth, Map<String, DoorPart> parts,
                                    double progress) {
        if (depth > MAX_GROUP_DEPTH) return;
        if (node instanceof ElementNode element) {
            DoorPart part = parts.get(element.element.uuid);
            if (part == null) part = parts.get(element.element.name);
            poseStack.pushPose();
            if (part != null) DoorTransforms.applyPixels(poseStack, DoorTransforms.local(part, progress));
            element.render(this, poseStack, buffers, light, overlay, depth);
            poseStack.popPose();
            return;
        }
        if (!(node instanceof GroupNode group) || !group.enabled) return;
        poseStack.pushPose();
        DoorPart part = resolvePart(group, parts);
        if (part != null) {
            DoorTransforms.applyPixels(poseStack, DoorTransforms.local(part, progress));
        } else {
            applyTransform(poseStack, group.origin, group.rotation);
        }
        for (Node child : group.children) {
            renderAnimatedNode(child, poseStack, buffers, light, overlay, depth + 1, parts, progress);
        }
        poseStack.popPose();
    }

    private static DoorPart resolvePart(GroupNode group, Map<String, DoorPart> parts) {
        DoorPart byUuid = parts.get(group.uuid);
        if (byUuid != null) return byUuid;
        DoorPart byId = parts.get(group.id);
        if (byId != null) return byId;
        return parts.get(group.name);
    }

    /**
     * Render one outliner group (or element) in local block coordinates.
     * Returns {@code false} when the requested alias does not exist.
     */
    public boolean renderGroup(PoseStack poseStack, MultiBufferSource buffers, int light,
                               int overlay, String alias) {
        Node node = resolve(alias);
        if (node == null) return false;
        poseStack.pushPose();
        // Blockbench's Generic format is pixel based.  Keeping all transforms
        // in pixel units until this single scale makes pivot math predictable.
        poseStack.scale(PIXEL, PIXEL, PIXEL);
        if (node == aliases.get("root")) {
            for (Node root : roots) root.render(this, poseStack, buffers, light, overlay, 0);
        } else if (node instanceof ElementNode) {
            // Element aliases are valid modelGroup values as well as groups.
            node.renderDirect(this, poseStack, buffers, light, overlay, 0);
        } else {
            node.render(this, poseStack, buffers, light, overlay, 0);
        }
        poseStack.popPose();
        return true;
    }

    /**
     * Render only the elements directly owned by an outliner group.
     *
     * <p>This is useful when the editor exposes nested groups as separate
     * animated parts.  The regular {@link #renderGroup} call recursively
     * renders child groups, which would draw child geometry once for the
     * parent and once again for the child part.  Native transforms on the
     * selected group are still applied; nested groups are intentionally left
     * to their own configured part.</p>
     */
    public boolean renderGroupDirect(PoseStack poseStack, MultiBufferSource buffers, int light,
                                     int overlay, String alias) {
        Node node = resolve(alias);
        if (node == null) return false;
        poseStack.pushPose();
        poseStack.scale(PIXEL, PIXEL, PIXEL);
        if (node == aliases.get("root")) {
            // For a synthetic root, draw only top-level elements.  Top-level
            // groups are rendered through their own aliases by the door
            // renderer, which avoids drawing nested configured parts twice.
            for (Node root : roots) {
                if (root instanceof ElementNode) {
                    root.renderDirect(this, poseStack, buffers, light, overlay, 0);
                }
            }
        } else {
            // Include native Blockbench ancestor transforms while limiting the
            // draw to the selected group's direct elements.  This prevents a
            // nested group from being rendered once through every configured
            // parent and once through its own animation part.
            renderDirectPath(this, roots, node, poseStack, buffers, light, overlay, 0);
        }
        poseStack.popPose();
        return true;
    }

    private static boolean renderDirectPath(BbModelDefinition model, List<Node> roots, Node target,
                                             PoseStack poseStack, MultiBufferSource buffers,
                                             int light, int overlay, int depth) {
        if (depth > MAX_GROUP_DEPTH) return false;
        for (Node candidate : roots) {
            if (sameNode(candidate, target)) {
                candidate.renderDirect(model, poseStack, buffers, light, overlay, depth);
                return true;
            }
            if (candidate instanceof GroupNode group) {
                poseStack.pushPose();
                applyTransform(poseStack, group.origin, group.rotation);
                if (renderDirectPath(model, group.children, target, poseStack, buffers,
                                     light, overlay, depth + 1)) {
                    poseStack.popPose();
                    return true;
                }
                poseStack.popPose();
            }
        }
        return false;
    }

    private static boolean sameNode(Node left, Node right) {
        if (left == right) return true;
        return left instanceof ElementNode a && right instanceof ElementNode b && a.element == b.element;
    }

    /** Render every top-level node without alias lookup (used by diagnostics). */
    public void renderUnscaled(PoseStack poseStack, MultiBufferSource buffers, int light, int overlay) {
        for (Node root : roots) root.render(this, poseStack, buffers, light, overlay, 0);
    }

    @Override
    public void close() {
        for (TextureSlot texture : textures) texture.close();
    }

    private Node resolve(String alias) {
        if (alias == null || alias.isBlank() || alias.equalsIgnoreCase("root")) {
            return aliases.get("root");
        }
        Node exact = aliases.get(alias);
        if (exact != null) return exact;
        String lower = alias.toLowerCase(Locale.ROOT);
        for (Map.Entry<String, Node> entry : aliases.entrySet()) {
            if (entry.getKey().toLowerCase(Locale.ROOT).equals(lower)) return entry.getValue();
        }
        return null;
    }

    private static void putAlias(Map<String, Node> aliases, String alias, Node node) {
        if (alias != null && !alias.isBlank()) aliases.putIfAbsent(alias, node);
    }

    private static void collectAliases(Node node, Map<String, Node> aliases) {
        if (node instanceof GroupNode group) {
            putAlias(aliases, group.name, group);
            putAlias(aliases, group.uuid, group);
            putAlias(aliases, group.id, group);
            for (Node child : group.children) collectAliases(child, aliases);
        }
    }

    private static void collectGroupNames(Node node, List<String> result) {
        if (!(node instanceof GroupNode group) || group.name.equals("root")) return;
        if (!result.contains(group.name)) result.add(group.name);
        for (Node child : group.children) collectGroupNames(child, result);
    }

    private static Map<String, JsonObject> catalogGroups(JsonArray rawGroups) {
        Map<String, JsonObject> catalog = new LinkedHashMap<>();
        if (rawGroups == null) return catalog;
        for (JsonElement value : rawGroups) {
            if (value == null || !value.isJsonObject()) continue;
            JsonObject object = value.getAsJsonObject();
            String uuid = text(object, "uuid", "");
            if (!uuid.isBlank()) catalog.put(uuid, object);
            String name = text(object, "name", "");
            if (!name.isBlank()) catalog.putIfAbsent(name, object);
        }
        return catalog;
    }

    private static Node parseOutlinerNode(JsonElement raw, List<Element> elements,
                                          Map<String, Node> aliases, boolean[] referenced,
                                          Map<String, JsonObject> groupCatalog, int depth) {
        if (depth > MAX_GROUP_DEPTH || raw == null || raw.isJsonNull()) return null;
        if (raw.isJsonPrimitive()) {
            String key = raw.getAsString();
            Node element = findNode(key, elements, aliases);
            if (element != null) {
                markReferenced(element, elements, referenced);
                return element;
            }
            JsonObject catalogued = groupCatalog.get(key);
            if (catalogued != null) {
                return parseOutlinerNode(catalogued, elements, aliases, referenced, groupCatalog, depth);
            }
            return null;
        }
        if (!raw.isJsonObject()) return null;
        JsonObject object = raw.getAsJsonObject();
        JsonArray children = array(object, "children");
        if (children == null) {
            String key = text(object, "uuid", text(object, "id", text(object, "name", "")));
            JsonObject catalogued = groupCatalog.get(key);
            if (catalogued != null && catalogued != object && array(catalogued, "children") != null) {
                return parseOutlinerNode(catalogued, elements, aliases, referenced, groupCatalog, depth);
            }
            Node node = findNode(key, elements, aliases);
            markReferenced(node, elements, referenced);
            return node;
        }
        JsonObject body = object;
        String uuid = text(object, "uuid", "");
        if (groupCatalog.containsKey(uuid)) {
            JsonObject catalogued = groupCatalog.get(uuid);
            if (catalogued != null) {
                body = mergeGroup(catalogued, object);
            }
        }
        String name = text(body, "name", "Group");
        String id = text(body, "id", "");
        GroupNode group = new GroupNode(name, uuid, id, vector(body, "origin"),
            rotation(body), enabled(body), new ArrayList<>());
        putAlias(aliases, name, group);
        putAlias(aliases, uuid, group);
        putAlias(aliases, id, group);
        for (JsonElement child : children) {
            Node parsed = parseOutlinerNode(child, elements, aliases, referenced, groupCatalog, depth + 1);
            if (parsed != null) group.children.add(parsed);
        }
        return group;
    }

    private static JsonObject mergeGroup(JsonObject catalogued, JsonObject outliner) {
        JsonObject merged = catalogued.deepCopy();
        if (outliner.has("children")) merged.add("children", outliner.get("children"));
        if (outliner.has("name") && text(merged, "name", "").isBlank()) merged.add("name", outliner.get("name"));
        return merged;
    }

    private static Node findNode(String key, List<Element> elements, Map<String, Node> aliases) {
        if (key == null || key.isBlank()) return null;
        Node direct = aliases.get(key);
        if (direct != null) return direct;
        try {
            int index = Integer.parseInt(key);
            if (index >= 0 && index < elements.size()) return new ElementNode(elements.get(index));
        } catch (NumberFormatException ignored) {
            // UUID/name form; no further action.
        }
        String lower = key.toLowerCase(Locale.ROOT);
        for (Map.Entry<String, Node> entry : aliases.entrySet()) {
            if (entry.getKey().toLowerCase(Locale.ROOT).equals(lower)) return entry.getValue();
        }
        return null;
    }

    private static void markReferenced(Node node, List<Element> elements, boolean[] referenced) {
        if (node instanceof ElementNode element) {
            int index = elements.indexOf(element.element);
            if (index >= 0 && index < referenced.length) referenced[index] = true;
        } else if (node instanceof GroupNode group) {
            for (Node child : group.children) markReferenced(child, elements, referenced);
        }
    }

    private static List<TextureSlot> parseTextures(JsonArray raw) {
        if (raw == null || raw.isEmpty()) return List.of();
        int limit = Math.min(raw.size(), 64);
        List<TextureSlot> result = new ArrayList<>(limit);
        for (int i = 0; i < limit; i++) {
            JsonElement value = raw.get(i);
            result.add(TextureSlot.parse(value != null && value.isJsonObject() ? value.getAsJsonObject() : null, i));
        }
        return result;
    }

    private static String readFormat(JsonObject root) {
        JsonObject meta = root.getAsJsonObject("meta");
        if (meta != null) {
            String format = text(meta, "model_format", text(meta, "format", ""));
            if (!format.isBlank()) return format;
        }
        return text(root, "model_format", "");
    }

    private static JsonArray array(JsonObject object, String key) {
        JsonElement value = object.get(key);
        return value != null && value.isJsonArray() ? value.getAsJsonArray() : null;
    }

    private static String text(JsonObject object, String key, String fallback) {
        JsonElement value = object.get(key);
        if (value != null && value.isJsonPrimitive()) {
            try {
                String text = value.getAsString();
                if (text != null && !text.isBlank()) return text;
            } catch (RuntimeException ignored) { }
        }
        return fallback;
    }

    private static boolean enabled(JsonObject object) {
        return bool(object, "visibility", bool(object, "visible", true))
            && bool(object, "export", true);
    }

    private static boolean bool(JsonObject object, String key, boolean fallback) {
        JsonElement value = object.get(key);
        if (value == null || !value.isJsonPrimitive()) return fallback;
        try { return value.getAsBoolean(); } catch (RuntimeException ignored) { return fallback; }
    }

    private static float[] vector(JsonObject object, String key) {
        JsonElement value = object.get(key);
        if (value == null || !value.isJsonArray() || value.getAsJsonArray().size() < 3) {
            return new float[] {0, 0, 0};
        }
        JsonArray array = value.getAsJsonArray();
        return new float[] {number(array.get(0), 0), number(array.get(1), 0), number(array.get(2), 0)};
    }

    private static float[] rotation(JsonObject object) {
        JsonElement value = object.get("rotation");
        if (value == null) return new float[] {0, 0, 0};
        if (value.isJsonArray()) {
            JsonArray array = value.getAsJsonArray();
            if (array.size() >= 3) return new float[] {number(array.get(0), 0), number(array.get(1), 0), number(array.get(2), 0)};
        }
        if (value.isJsonObject()) {
            JsonObject objectValue = value.getAsJsonObject();
            if (objectValue.has("x") || objectValue.has("y") || objectValue.has("z")) {
                return new float[] {number(objectValue, "x", 0), number(objectValue, "y", 0), number(objectValue, "z", 0)};
            }
            float angle = number(objectValue, "angle", 0);
            String axis = text(objectValue, "axis", "y").toLowerCase(Locale.ROOT);
            return switch (axis) {
                case "x" -> new float[] {angle, 0, 0};
                case "z" -> new float[] {0, 0, angle};
                default -> new float[] {0, angle, 0};
            };
        }
        return new float[] {0, 0, 0};
    }

    private static float number(JsonObject object, String key, float fallback) {
        JsonElement value = object.get(key);
        return number(value, fallback);
    }

    private static float number(JsonElement value, float fallback) {
        if (value == null || !value.isJsonPrimitive()) return fallback;
        try {
            float result = value.getAsFloat();
            return finite(result, fallback);
        } catch (RuntimeException ignored) { return fallback; }
    }

    private static float finite(float value, float fallback) {
        return Float.isFinite(value) ? Mth.clamp(value, -COORDINATE_LIMIT, COORDINATE_LIMIT) : fallback;
    }

    private abstract static class Node {
        abstract void render(BbModelDefinition model, PoseStack poseStack, MultiBufferSource buffers,
                             int light, int overlay, int depth);

        abstract void renderDirect(BbModelDefinition model, PoseStack poseStack, MultiBufferSource buffers,
                                    int light, int overlay, int depth);
    }

    private static final class ElementNode extends Node {
        private final Element element;
        private ElementNode(Element element) { this.element = element; }

        @Override
        void render(BbModelDefinition model, PoseStack poseStack, MultiBufferSource buffers,
                    int light, int overlay, int depth) {
            element.render(model, poseStack, buffers, light, overlay);
        }

        @Override
        void renderDirect(BbModelDefinition model, PoseStack poseStack, MultiBufferSource buffers,
                          int light, int overlay, int depth) {
            element.render(model, poseStack, buffers, light, overlay);
        }
    }

    private static final class GroupNode extends Node {
        private final String name;
        private final String uuid;
        private final String id;
        private final float[] origin;
        private final float[] rotation;
        private final boolean enabled;
        private final List<Node> children;

        private GroupNode(String name, String uuid, float[] origin, float[] rotation,
                          boolean enabled, List<Node> children) {
            this(name, uuid, "", origin, rotation, enabled, children);
        }

        private GroupNode(String name, String uuid, String id, float[] origin, float[] rotation,
                          boolean enabled, List<Node> children) {
            this.name = name == null || name.isBlank() ? "Group" : name;
            this.uuid = uuid == null ? "" : uuid;
            this.id = id == null ? "" : id;
            this.origin = origin == null ? new float[] {0, 0, 0} : origin;
            this.rotation = rotation == null ? new float[] {0, 0, 0} : rotation;
            this.enabled = enabled;
            this.children = children == null ? new ArrayList<>() : children;
        }

        @Override
        void render(BbModelDefinition model, PoseStack poseStack, MultiBufferSource buffers,
                    int light, int overlay, int depth) {
            if (!enabled || depth > MAX_GROUP_DEPTH) return;
            poseStack.pushPose();
            applyLocalOrigin(poseStack, origin, rotation);
            for (Node child : children) child.render(model, poseStack, buffers, light, overlay, depth + 1);
            poseStack.popPose();
        }

        @Override
        void renderDirect(BbModelDefinition model, PoseStack poseStack, MultiBufferSource buffers,
                          int light, int overlay, int depth) {
            if (!enabled || depth > MAX_GROUP_DEPTH) return;
            poseStack.pushPose();
            applyLocalOrigin(poseStack, origin, rotation);
            for (Node child : children) {
                if (child instanceof ElementNode) {
                    child.renderDirect(model, poseStack, buffers, light, overlay, depth + 1);
                }
            }
            poseStack.popPose();
        }
    }

    private static final class Element {
        private final String name;
        private final String uuid;
        private final String id;
        private final boolean visible;
        private final boolean mesh;
        private final float[] from;
        private final float[] to;
        private final float[] origin;
        private final float[] rotation;
        private final float inflate;
        private final Map<String, Face> faces;
        private final Map<String, float[]> vertices;
        private final List<MeshFace> meshFaces;

        private Element(String name, String uuid, String id, boolean visible, boolean mesh,
                        float[] from, float[] to, float[] origin, float[] rotation, float inflate,
                        Map<String, Face> faces, Map<String, float[]> vertices, List<MeshFace> meshFaces) {
            this.name = name;
            this.uuid = uuid;
            this.id = id;
            this.visible = visible;
            this.mesh = mesh;
            this.from = from;
            this.to = to;
            this.origin = origin;
            this.rotation = rotation;
            this.inflate = inflate;
            this.faces = faces;
            this.vertices = vertices;
            this.meshFaces = meshFaces;
        }

        static Element parse(JsonObject object, int index) {
            String name = text(object, "name", "Element " + (index + 1));
            String uuid = text(object, "uuid", "");
            String id = text(object, "id", "");
            boolean mesh = isMesh(object);
            float[] from = vector(object, "from");
            float[] to = vector(object, "to");
            float[] origin = object.has("origin") ? vector(object, "origin") : midpoint(from, to);
            float[] rotation = rotation(object);
            float inflate = Math.max(0, Math.min(64, number(object, "inflate", 0)));
            Map<String, Face> faces = parseCubeFaces(object.getAsJsonObject("faces"));
            Map<String, float[]> vertices = parseVertices(object.getAsJsonObject("vertices"));
            List<MeshFace> meshFaces = parseMeshFaces(object.getAsJsonObject("faces"));
            return new Element(name, uuid, id, enabled(object), mesh, from, to, origin, rotation,
                inflate, faces, vertices, meshFaces);
        }

        void render(BbModelDefinition model, PoseStack poseStack, MultiBufferSource buffers,
                    int light, int overlay) {
            if (!visible) return;
            poseStack.pushPose();
            if (mesh && !meshFaces.isEmpty()) {
                // Mesh vertices are local to origin (Armourers BlockBenchExporter).
                applyLocalOrigin(poseStack, origin, rotation);
                renderMesh(model, poseStack, buffers, light, overlay);
            } else {
                // Cube from/to are global pixel coords; rotate around origin.
                applyTransform(poseStack, origin, rotation);
                renderCube(model, poseStack, buffers, light, overlay);
            }
            poseStack.popPose();
        }

        private void renderCube(BbModelDefinition model, PoseStack poseStack, MultiBufferSource buffers,
                                int light, int overlay) {
            float minX = from[0] - inflate;
            float minY = from[1] - inflate;
            float minZ = from[2] - inflate;
            float maxX = to[0] + inflate;
            float maxY = to[1] + inflate;
            float maxZ = to[2] + inflate;
            renderCubeFace(model, poseStack, buffers, light, overlay, "north", minX, minY, minZ, maxX, maxY, maxZ,
                new float[] {0, 0, 16, 16}, new float[] {0, 0, -1});
            renderCubeFace(model, poseStack, buffers, light, overlay, "south", minX, minY, minZ, maxX, maxY, maxZ,
                new float[] {0, 0, 16, 16}, new float[] {0, 0, 1});
            renderCubeFace(model, poseStack, buffers, light, overlay, "west", minX, minY, minZ, maxX, maxY, maxZ,
                new float[] {0, 0, 16, 16}, new float[] {-1, 0, 0});
            renderCubeFace(model, poseStack, buffers, light, overlay, "east", minX, minY, minZ, maxX, maxY, maxZ,
                new float[] {0, 0, 16, 16}, new float[] {1, 0, 0});
            renderCubeFace(model, poseStack, buffers, light, overlay, "up", minX, minY, minZ, maxX, maxY, maxZ,
                new float[] {0, 0, 16, 16}, new float[] {0, 1, 0});
            renderCubeFace(model, poseStack, buffers, light, overlay, "down", minX, minY, minZ, maxX, maxY, maxZ,
                new float[] {0, 0, 16, 16}, new float[] {0, -1, 0});
        }

        private void renderCubeFace(BbModelDefinition model, PoseStack poseStack, MultiBufferSource buffers,
                                    int light, int overlay, String side, float minX, float minY, float minZ,
                                    float maxX, float maxY, float maxZ, float[] fallbackUv, float[] normal) {
            Face face = faces.get(side);
            float[] uv = face == null ? fallbackUv : face.uv;
            TextureSlot texture = model.texture(face == null ? -1 : face.texture);
                VertexConsumer consumer = buffers.getBuffer(texture.buffer());
            float[][] points = cubePoints(side, minX, minY, minZ, maxX, maxY, maxZ);
            float[][] uvs = shiftedUv(uv, face == null ? 0 : face.rotation);
            for (int i = 0; i < 4; i++) vertex(consumer, poseStack, points[i], uvs[i], normal, texture, light, overlay);
        }

        private void renderMesh(BbModelDefinition model, PoseStack poseStack, MultiBufferSource buffers,
                                int light, int overlay) {
            for (MeshFace face : meshFaces) {
                List<String> ids = face.vertices;
                if (ids.size() < 3) continue;
                TextureSlot texture = model.texture(face.texture);
            VertexConsumer consumer = buffers.getBuffer(texture.buffer());
                List<float[]> points = new ArrayList<>();
                List<float[]> uvs = new ArrayList<>();
                for (String id : ids) {
                    float[] point = vertices.get(id);
                    if (point == null) {
                        points.clear();
                        break;
                    }
                    points.add(point);
                    uvs.add(face.uv(id));
                }
                if (points.size() < 3) continue;
                List<int[]> triangles = triangulate(points);
                for (int[] tri : triangles) {
                    float[] a = points.get(tri[0]);
                    float[] b = points.get(tri[1]);
                    float[] c = points.get(tri[2]);
                    float[] normal = triangleNormal(a, b, c);
                    emitMeshVertex(consumer, poseStack, a, uvs.get(tri[0]), normal, texture, light, overlay);
                    emitMeshVertex(consumer, poseStack, b, uvs.get(tri[1]), normal, texture, light, overlay);
                    emitMeshVertex(consumer, poseStack, c, uvs.get(tri[2]), normal, texture, light, overlay);
                    emitMeshVertex(consumer, poseStack, c, uvs.get(tri[2]), normal, texture, light, overlay);
                }
            }
        }
    }

    private static boolean isMesh(JsonObject object) {
        if (object == null) return false;
        String type = text(object, "type", "").toLowerCase(Locale.ROOT);
        if (type.equals("mesh")) return true;
        JsonElement faces = object.get("faces");
        if (object.has("vertices") && faces != null && faces.isJsonObject()) {
            for (Map.Entry<String, JsonElement> entry : faces.getAsJsonObject().entrySet()) {
                if (entry.getValue() != null && entry.getValue().isJsonObject()
                    && entry.getValue().getAsJsonObject().has("vertices")) {
                    return true;
                }
            }
        }
        return false;
    }

    private static float[][] cubePoints(String side, float minX, float minY, float minZ,
                                        float maxX, float maxY, float maxZ) {
        return switch (side) {
            case "north" -> new float[][] {{maxX, maxY, minZ}, {maxX, minY, minZ}, {minX, minY, minZ}, {minX, maxY, minZ}};
            case "south" -> new float[][] {{minX, maxY, maxZ}, {minX, minY, maxZ}, {maxX, minY, maxZ}, {maxX, maxY, maxZ}};
            case "west" -> new float[][] {{minX, maxY, minZ}, {minX, minY, minZ}, {minX, minY, maxZ}, {minX, maxY, maxZ}};
            case "east" -> new float[][] {{maxX, maxY, maxZ}, {maxX, minY, maxZ}, {maxX, minY, minZ}, {maxX, maxY, minZ}};
            case "up" -> new float[][] {{minX, maxY, minZ}, {minX, maxY, maxZ}, {maxX, maxY, maxZ}, {maxX, maxY, minZ}};
            default -> new float[][] {{minX, minY, maxZ}, {minX, minY, minZ}, {maxX, minY, minZ}, {maxX, minY, maxZ}};
        };
    }

    private static float[][] shiftedUv(float[] uv, int rotation) {
        float[][] base = new float[][] {{uv[0], uv[1]}, {uv[0], uv[3]}, {uv[2], uv[3]}, {uv[2], uv[1]}};
        int shift = Math.floorMod(rotation, 360) / 90;
        float[][] result = new float[4][2];
        for (int i = 0; i < 4; i++) result[i] = base[(i + shift) & 3];
        return result;
    }

    private static void vertex(VertexConsumer consumer, PoseStack poseStack, float[] point, float[] uv,
                               float[] normal, TextureSlot texture, int light, int overlay) {
        consumer.addVertex(poseStack.last().pose(), point[0], point[1], point[2])
            .setColor(0xFFFFFFFF)
            .setUv(uv[0] / texture.width, uv[1] / texture.height)
            .setOverlay(overlay)
            .setLight(light)
            .setNormal(poseStack.last(), normal[0], normal[1], normal[2]);
    }

    private static void emitMeshVertex(VertexConsumer consumer, PoseStack poseStack, float[] point, float[] uv,
                                       float[] normal, TextureSlot texture, int light, int overlay) {
        vertex(consumer, poseStack, point, uv, normal, texture, light, overlay);
    }

    private static void applyTransform(PoseStack poseStack, float[] origin, float[] rotation) {
        if (origin[0] == 0 && origin[1] == 0 && origin[2] == 0
            && rotation[0] == 0 && rotation[1] == 0 && rotation[2] == 0) return;
        poseStack.translate(origin[0], origin[1], origin[2]);
        applyRotation(poseStack, rotation);
        poseStack.translate(-origin[0], -origin[1], -origin[2]);
    }

    private static void applyLocalOrigin(PoseStack poseStack, float[] origin, float[] rotation) {
        poseStack.translate(origin[0], origin[1], origin[2]);
        applyRotation(poseStack, rotation);
    }

    private static void localizeTree(List<Node> nodes, float[] parentOrigin) {
        if (nodes == null) return;
        for (Node node : nodes) {
            if (node instanceof GroupNode group) {
                float[] world = group.origin.clone();
                group.origin[0] -= parentOrigin[0];
                group.origin[1] -= parentOrigin[1];
                group.origin[2] -= parentOrigin[2];
                localizeTree(group.children, world);
            } else if (node instanceof ElementNode element) {
                Element el = element.element;
                subtract(el.origin, parentOrigin);
                if (!el.mesh) {
                    subtract(el.from, parentOrigin);
                    subtract(el.to, parentOrigin);
                }
            }
        }
    }

    private static void subtract(float[] value, float[] parent) {
        value[0] -= parent[0];
        value[1] -= parent[1];
        value[2] -= parent[2];
    }

    private static void applyRotation(PoseStack poseStack, float[] rotation) {
        if (rotation[0] != 0) poseStack.mulPose(com.mojang.math.Axis.XP.rotationDegrees(rotation[0]));
        if (rotation[1] != 0) poseStack.mulPose(com.mojang.math.Axis.YP.rotationDegrees(rotation[1]));
        if (rotation[2] != 0) poseStack.mulPose(com.mojang.math.Axis.ZP.rotationDegrees(rotation[2]));
    }

    private TextureSlot texture(int index) {
        if (index >= 0 && index < textures.size()) return textures.get(index);
        if (!textures.isEmpty()) return textures.getFirst();
        return TextureSlot.FALLBACK;
    }

    private static int textureIndex(JsonObject object) {
        JsonElement value = object.get("texture");
        if (value == null || value.isJsonNull()) return 0;
        if (value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()) {
            try { return Integer.parseInt(value.getAsString()); }
            catch (NumberFormatException ignored) { return 0; }
        }
        return (int) number(value, 0);
    }

    private static Map<String, Face> parseCubeFaces(JsonObject object) {
        if (object == null) return Map.of();
        Map<String, Face> result = new HashMap<>();
        for (String side : List.of("north", "south", "west", "east", "up", "down")) {
            JsonElement value = object.get(side);
            if (value != null && value.isJsonObject()) result.put(side, Face.parse(value.getAsJsonObject()));
        }
        return Map.copyOf(result);
    }

    private static Map<String, float[]> parseVertices(JsonObject object) {
        if (object == null) return Map.of();
        Map<String, float[]> result = new LinkedHashMap<>();
        int count = 0;
        for (Map.Entry<String, JsonElement> entry : object.entrySet()) {
            if (count++ >= MAX_MESH_VERTICES) continue;
            JsonElement raw = entry.getValue();
            if (raw != null && raw.isJsonArray() && raw.getAsJsonArray().size() >= 3) {
                JsonArray value = raw.getAsJsonArray();
                result.put(entry.getKey(), new float[] {number(value.get(0), 0), number(value.get(1), 0), number(value.get(2), 0)});
            } else if (raw != null && raw.isJsonObject()) {
                JsonObject value = raw.getAsJsonObject();
                result.put(entry.getKey(), new float[] {number(value, "x", 0), number(value, "y", 0), number(value, "z", 0)});
            }
        }
        return Map.copyOf(result);
    }

    private static List<MeshFace> parseMeshFaces(JsonObject object) {
        if (object == null) return List.of();
        List<MeshFace> result = new ArrayList<>();
        for (Map.Entry<String, JsonElement> entry : object.entrySet()) {
            if (result.size() >= MAX_MESH_FACES || !entry.getValue().isJsonObject()) continue;
            JsonObject value = entry.getValue().getAsJsonObject();
            JsonElement rawVertices = value.get("vertices");
            if (rawVertices == null || !rawVertices.isJsonArray()) continue;
            List<String> vertices = new ArrayList<>();
            JsonArray array = rawVertices.getAsJsonArray();
            for (int i = 0; i < array.size() && vertices.size() < MAX_FACE_VERTICES; i++) {
                if (array.get(i).isJsonPrimitive()) vertices.add(array.get(i).getAsString());
            }
            if (vertices.size() < 3) continue;
            Map<String, float[]> uv = new LinkedHashMap<>();
            JsonElement rawUv = value.get("uv");
            if (rawUv != null && rawUv.isJsonObject()) {
                for (Map.Entry<String, JsonElement> uvEntry : rawUv.getAsJsonObject().entrySet()) {
                    JsonElement pair = uvEntry.getValue();
                    if (pair != null && pair.isJsonArray() && pair.getAsJsonArray().size() >= 2) {
                        JsonArray p = pair.getAsJsonArray();
                        uv.put(uvEntry.getKey(), new float[] {number(p.get(0), 0), number(p.get(1), 0)});
                    }
                }
            }
            int texture = textureIndex(value);
            result.add(new MeshFace(List.copyOf(vertices), Map.copyOf(uv), texture));
        }
        return List.copyOf(result);
    }

    private static float[] midpoint(float[] a, float[] b) {
        return new float[] {(a[0] + b[0]) * 0.5F, (a[1] + b[1]) * 0.5F, (a[2] + b[2]) * 0.5F};
    }

    private static float[] triangleNormal(float[] a, float[] b, float[] c) {
        Vector3f ab = new Vector3f(b[0] - a[0], b[1] - a[1], b[2] - a[2]);
        Vector3f ac = new Vector3f(c[0] - a[0], c[1] - a[1], c[2] - a[2]);
        Vector3f normal = ab.cross(ac);
        if (normal.lengthSquared() < 1.0e-8F) return new float[] {0, 1, 0};
        normal.normalize();
        return new float[] {normal.x(), normal.y(), normal.z()};
    }

    private static List<int[]> triangulate(List<float[]> points) {
        List<int[]> triangles = new ArrayList<>();
        if (points.size() == 3) {
            triangles.add(new int[] {0, 1, 2});
            return triangles;
        }
        if (points.size() == 4) {
            triangles.add(new int[] {0, 1, 2});
            triangles.add(new int[] {0, 2, 3});
            return triangles;
        }
        for (int i = 1; i + 1 < points.size(); i++) {
            triangles.add(new int[] {0, i, i + 1});
        }
        return triangles;
    }

    private record Face(float[] uv, int texture, int rotation) {
        static Face parse(JsonObject object) {
            float[] uv = new float[] {0, 0, 16, 16};
            JsonElement raw = object.get("uv");
            if (raw != null && raw.isJsonArray() && raw.getAsJsonArray().size() >= 4) {
                JsonArray array = raw.getAsJsonArray();
                uv = new float[] {number(array.get(0), 0), number(array.get(1), 0),
                    number(array.get(2), 16), number(array.get(3), 16)};
            }
            int texture = textureIndex(object);
            int rotation = (int) number(object, "rotation", 0);
            rotation = Math.floorMod(rotation, 360);
            rotation -= rotation % 90;
            return new Face(uv, texture, rotation);
        }
    }

    private record MeshFace(List<String> vertices, Map<String, float[]> uvByVertex, int texture) {
        float[] uv(String vertex) {
            float[] value = uvByVertex.get(vertex);
            return value == null ? new float[] {0, 0} : value;
        }
    }

    private enum AlphaMode { OPAQUE, CUTOUT, TRANSLUCENT }

    private static final class TextureSlot implements AutoCloseable {
        private static final TextureSlot FALLBACK = new TextureSlot(null, FALLBACK_TEXTURE, 16, 16, AlphaMode.OPAQUE);
        private final DynamicTexture dynamic;
        private final ResourceLocation location;
        private final float width;
        private final float height;
        private final AlphaMode alpha;

        private TextureSlot(DynamicTexture dynamic, ResourceLocation location, float width, float height, AlphaMode alpha) {
            this.dynamic = dynamic;
            this.location = location;
            this.width = width <= 0 ? 16 : width;
            this.height = height <= 0 ? 16 : height;
            this.alpha = alpha == null ? AlphaMode.OPAQUE : alpha;
        }

        static TextureSlot parse(JsonObject object, int index) {
            if (object == null) return FALLBACK;
            String source = text(object, "source", "");
            if (source.isBlank()) source = text(object, "src", "");
            if (source.isBlank()) {
                JsonElement image = object.get("image");
                if (image != null && image.isJsonPrimitive()) source = image.getAsString();
            }
            String id = "omiyaaw/bbmodel/" + Integer.toUnsignedString(source.hashCode(), 16) + "/" + index;
            try {
                byte[] bytes = embeddedBytes(source);
                if (bytes == null) return FALLBACK;
                NativeImage image = NativeImage.read(new ByteArrayInputStream(bytes));
                AlphaMode alpha = detectAlpha(image);
                DynamicTexture dynamic = new DynamicTexture(image);
                dynamic.setFilter(false, false);
                ResourceLocation location = ResourceLocation.fromNamespaceAndPath("omiyaaw", id);
                Minecraft.getInstance().getTextureManager().register(location, dynamic);
                float width = number(object, "uv_width", image.getWidth());
                float height = number(object, "uv_height", image.getHeight());
                return new TextureSlot(dynamic, location, width, height, alpha);
            } catch (Throwable ignored) {
                return FALLBACK;
            }
        }

        ResourceLocation location() { return location; }

        RenderType buffer() {
            return switch (alpha) {
                case OPAQUE -> RenderType.entitySolid(location);
                case CUTOUT -> RenderType.entityCutoutNoCull(location);
                case TRANSLUCENT -> RenderType.itemEntityTranslucentCull(location);
            };
        }

        private static AlphaMode detectAlpha(NativeImage image) {
            boolean hole = false;
            boolean glass = false;
            int width = image.getWidth();
            int height = image.getHeight();
            int stepX = Math.max(1, width / 96);
            int stepY = Math.max(1, height / 96);
            for (int y = 0; y < height; y += stepY) {
                for (int x = 0; x < width; x += stepX) {
                    int a = FastColor.ABGR32.alpha(image.getPixelRGBA(x, y));
                    if (a < 255) hole = true;
                    if (a > 8 && a < 248) glass = true;
                }
            }
            if (glass) return AlphaMode.TRANSLUCENT;
            if (hole) return AlphaMode.CUTOUT;
            return AlphaMode.OPAQUE;
        }

        @Override
        public void close() {
            if (dynamic != null) {
                try { Minecraft.getInstance().getTextureManager().release(location); }
                catch (Throwable ignored) { }
            }
        }

        private static byte[] embeddedBytes(String source) {
            if (source == null || source.isBlank()) return null;
            String trimmed = source.trim();
            int marker = trimmed.toLowerCase(Locale.ROOT).indexOf("base64,");
            String payload = marker >= 0 ? trimmed.substring(marker + 7) : trimmed;
            payload = payload.replaceAll("\\s", "");
            try { return Base64.getDecoder().decode(payload); }
            catch (IllegalArgumentException ignored) {
                try { return Base64.getMimeDecoder().decode(payload); }
                catch (IllegalArgumentException ignoredAgain) { return null; }
            }
        }
    }
}
