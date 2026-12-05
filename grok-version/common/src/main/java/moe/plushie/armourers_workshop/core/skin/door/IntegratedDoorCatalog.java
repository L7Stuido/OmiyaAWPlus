package moe.plushie.armourers_workshop.core.skin.door;

import moe.plushie.armourers_workshop.core.skin.Skin;
import moe.plushie.armourers_workshop.core.skin.part.SkinPart;
import moe.plushie.armourers_workshop.core.skin.property.SkinProperties;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** Compiles the source UUIDs retained on imported parts into editable door bindings. */
public final class IntegratedDoorCatalog {
    public static final String CONFIG = "omiya:door_config";
    private static final Pattern SEPARATOR = Pattern.compile("\\s*[·•|:：]\\s*");
    private static final Pattern END_ACTION = Pattern.compile(
            "(?:[\\s_.-]*(?:开启|关闭|打开|关上|推开|开门|关门|opening|closing|opened|closed|open|close))$", Pattern.CASE_INSENSITIVE);
    private static final Pattern DOOR = Pattern.compile("门|扉|ドア|door", Pattern.CASE_INSENSITIVE);
    private static final Pattern CONTROL = Pattern.compile("按钮|按鈕|开关|開關|ボタン|button|switch", Pattern.CASE_INSENSITIVE);
    private static final Pattern LEAF = Pattern.compile("门扇|門扇|扉板|door[ _.-]*(?:leaf|panel)|^(?:left|right)[ _.-]*leaf$",
            Pattern.CASE_INSENSITIVE);

    public enum Role { LEAF, BUTTON, LINKAGE, CANDIDATE }
    public record Node(String id, String name, Role role) {}
    public record Door(String id, String name, String openClip, String closeClip, int durationTicks,
                       List<Node> nodes, boolean needsReview) {
        public Door { nodes = List.copyOf(nodes); }
    }

    private record SourceNode(String id, String name, int index) {}
    private record Clip(String id, String name, List<SourceNode> nodes) {}
    private record DoorClip(Clip clip, String title, boolean close) {}

    private IntegratedDoorCatalog() {}

    public static List<Door> from(Skin skin) {
        if (skin == null || skin.animations().isEmpty()) return List.of();
        var clips = new LinkedHashMap<String, Clip>();
        collect(skin.parts(), clips);
        var durations = new HashMap<String, Integer>();
        var duplicateNames = new HashSet<String>();
        for (var animation : skin.animations()) {
            int ticks = Math.clamp(Math.round(animation.duration() * 20), 1, 1200);
            if (durations.put(animation.name(), ticks) != null) duplicateNames.add(animation.name());
        }
        var byTitle = new LinkedHashMap<String, List<DoorClip>>();
        for (var clip : clips.values()) {
            if (!durations.containsKey(clip.name())) continue;
            String title = SEPARATOR.split(clip.name(), 2)[0].strip();
            String stem = END_ACTION.matcher(title).replaceFirst("").strip();
            if (!stem.isEmpty() && DOOR.matcher(stem).find()) title = stem;
            if (!DOOR.matcher(title).find() || CONTROL.matcher(title).find()) continue;
            String action = clip.name().toLowerCase(Locale.ROOT);
            boolean close = action.contains("关闭") || action.contains("关上") || action.contains("关门")
                    || action.contains("閉") || action.contains("close") || action.contains("closing");
            var key = title.toLowerCase(Locale.ROOT);
            byTitle.computeIfAbsent(key, ignored -> new ArrayList<>()).add(new DoorClip(clip, title, close));
        }
        var result = new ArrayList<Door>();
        for (var group : byTitle.values()) {
            var opening = group.stream().filter(c -> !c.close()).toList();
            var closing = group.stream().filter(DoorClip::close).toList();
            for (var open : opening) {
                var close = closing.size() == 1 && opening.size() == 1 ? closing.getFirst().clip() : null;
                var members = new LinkedHashMap<String, Node>();
                addNodes(members, open);
                if (close != null) addNodes(members, new DoorClip(close, open.title(), true));
                boolean ambiguous = opening.size() != 1 || closing.size() > 1 || duplicateNames.contains(open.clip().name())
                        || (close != null && duplicateNames.contains(close.name()))
                        || members.values().stream().noneMatch(n -> n.role() == Role.LEAF);
                // Identically named targets cannot be resolved by AW's name-based clip player.
                Set<String> names = new HashSet<>();
                for (var node : members.values()) {
                    if (!names.add(node.name()) || node.role() == Role.CANDIDATE) ambiguous = true;
                }
                result.add(new Door(open.clip().id(), open.title(), open.clip().name(), close == null ? "" : close.name(),
                        durations.get(open.clip().name()), List.copyOf(members.values()), ambiguous));
            }
        }
        // Shared animated bones need an explicit owner before independent playback.
        Set<String> seen = new HashSet<>();
        Set<String> shared = new HashSet<>();
        for (var door : result) for (var node : door.nodes()) if (!seen.add(node.id())) shared.add(node.id());
        if (!shared.isEmpty()) result.replaceAll(door -> door.needsReview() || door.nodes().stream().noneMatch(n -> shared.contains(n.id()))
                ? door : new Door(door.id(), door.name(), door.openClip(), door.closeClip(), door.durationTicks(), door.nodes(), true));
        return List.copyOf(result);
    }

    private static void addNodes(Map<String, Node> nodes, DoorClip binding) {
        binding.clip().nodes().sort(java.util.Comparator.comparingInt(SourceNode::index));
        for (var node : binding.clip().nodes()) {
            String name = node.name().strip();
            Role role;
            if (CONTROL.matcher(name).find()) role = Role.BUTTON;
            else if (name.equalsIgnoreCase(binding.title()) || LEAF.matcher(name).find()) role = Role.LEAF;
            else if (name.startsWith(binding.title()) && !name.equals(binding.title())) role = Role.LINKAGE;
            else if (DOOR.matcher(name).find()) role = Role.CANDIDATE;
            else role = Role.LINKAGE;
            nodes.putIfAbsent(node.id(), new Node(node.id(), name, role));
        }
    }

    private static void collect(List<SkinPart> parts, Map<String, Clip> clips) {
        for (var part : parts) {
            var properties = part.properties();
            if (properties.get("omiya:blockbench_node") instanceof String id
                    && properties.get("omiya:blockbench_tracks") instanceof List<?> tracks) {
                for (Object raw : tracks) {
                    if (!(raw instanceof SkinProperties track) || !(track.get("animationId") instanceof String clipId)
                            || clipId.isBlank() || !(track.get("animationName") instanceof String name)
                            || !(track.get("trackIndex") instanceof Number index)) continue;
                    var clip = clips.computeIfAbsent(clipId, ignored -> new Clip(clipId, name, new ArrayList<>()));
                    clip.nodes().add(new SourceNode(id, part.name() == null ? "" : part.name(), index.intValue()));
                }
            }
            collect(part.children(), clips);
        }
    }
}
