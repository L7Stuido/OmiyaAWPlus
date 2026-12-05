package jp.omiyalab.omiyadoors.client.model;

import com.google.gson.*;

import org.joml.Vector3f;

import java.util.*;

/**
 * Numeric Blockbench bone clips sampled by seconds. No expression evaluation or effect execution.
 */
public final class BbAnimation {
    private final String id, name;
    private final double length;
    private final Map<String, Bone> bones;
    private final String unsupported;

    private BbAnimation(
            String id, String name, double length, Map<String, Bone> bones, String unsupported) {
        this.id = id;
        this.name = name;
        this.length = length;
        this.bones = Map.copyOf(bones);
        this.unsupported = unsupported;
    }

    public String id() {
        return id;
    }

    public String name() {
        return name;
    }

    public double seconds() {
        return length;
    }

    public String unsupported() {
        return unsupported;
    }

    public record Sample(Vector3f position, Vector3f rotation, Vector3f scale) {}

    private record Handles(
            Vector3f leftTime, Vector3f leftValue, Vector3f rightTime, Vector3f rightValue) {}

    private record Key(
            double time, Vector3f before, Vector3f after, String interpolation, Handles handles) {}

    private record Bone(Map<String, List<Key>> tracks) {}

    public Sample sample(String bone, double seconds) {
        Bone target = bones.get(bone);
        if (target == null) return null;
        double t = Math.clamp(seconds, 0, length);
        return new Sample(
                value(target, "position", t),
                value(target, "rotation", t),
                value(target, "scale", t));
    }

    private static Vector3f value(Bone bone, String channel, double t) {
        List<Key> keys = bone.tracks.get(channel);
        if (keys == null || keys.isEmpty()) return new Vector3f(channel.equals("scale") ? 1 : 0);
        int lo = 0, hi = keys.size();
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (keys.get(mid).time <= t) lo = mid + 1;
            else hi = mid;
        }
        if (lo == 0) return new Vector3f(keys.getFirst().before);
        Key a = keys.get(lo - 1);
        if (lo == keys.size() || a.interpolation.equals("step")) return new Vector3f(a.after);
        Key b = keys.get(lo);
        float u = (float) ((t - a.time) / (b.time - a.time));
        if (a.interpolation.equals("catmullrom") || b.interpolation.equals("catmullrom")) {
            var p = keys.get(Math.max(0, lo - 2)).after;
            var q = keys.get(Math.min(keys.size() - 1, lo + 1)).before;
            return new Vector3f(
                    cubic(p.x, a.after.x, b.before.x, q.x, u),
                    cubic(p.y, a.after.y, b.before.y, q.y, u),
                    cubic(p.z, a.after.z, b.before.z, q.z, u));
        }
        if (a.interpolation.equals("bezier") || b.interpolation.equals("bezier")) {
            var result = new Vector3f();
            for (int axis = 0; axis < 3; axis++) {
                float dt = (float) (b.time - a.time);
                float x1 = Math.clamp(a.handles.rightTime.get(axis) / dt, 0f, 1f);
                float x2 = 1 + Math.clamp(b.handles.leftTime.get(axis) / dt, -1f, 0f);
                float low = 0, high = 1;
                for (int i = 0; i < 20; i++) {
                    float mid = (low + high) * 0.5f;
                    if (bezier(0, x1, x2, 1, mid) < u) low = mid;
                    else high = mid;
                }
                float start = a.after.get(axis), end = b.before.get(axis);
                result.setComponent(
                        axis,
                        bezier(
                                start,
                                start + a.handles.rightValue.get(axis),
                                end + b.handles.leftValue.get(axis),
                                end,
                                (low + high) * 0.5f));
            }
            return result;
        }
        return a.after.lerp(b.before, u, new Vector3f());
    }

    private static float bezier(float a, float b, float c, float d, float t) {
        float u = 1 - t;
        return u * u * u * a + 3 * u * u * t * b + 3 * u * t * t * c + t * t * t * d;
    }

    private static Vector3f handle(JsonObject frame, String key, float fallback) {
        if (!(frame.get(key) instanceof JsonArray a) || a.size() != 3)
            return new Vector3f(fallback);
        return new Vector3f(
                finite(a.get(0), fallback), finite(a.get(1), fallback), finite(a.get(2), fallback));
    }

    private static float cubic(float p, float a, float b, float q, float t) {
        return 0.5f
                * (2 * a
                        + (b - p) * t
                        + (2 * p - 5 * a + 4 * b - q) * t * t
                        + (-p + 3 * a - 3 * b + q) * t * t * t);
    }

    static List<BbAnimation> read(JsonObject root) {
        if (!(root.get("animations") instanceof JsonArray animations)) return List.of();
        List<BbAnimation> result = new ArrayList<>();
        for (JsonElement raw : animations) {
            if (!(raw instanceof JsonObject clip)) continue;
            String name = text(clip, "name", "Animation"), id = text(clip, "uuid", name);
            Map<String, Bone> bones = new HashMap<>();
            String error = "";
            double length = 0;
            try {
                length = finite(clip.get("length"), 0);
                if (clip.get("animators") instanceof JsonObject animators)
                    for (var item : animators.entrySet()) {
                        JsonObject bone = item.getValue().getAsJsonObject();
                        if (!text(bone, "type", "bone").equals("bone")) continue;
                        if (Boolean.parseBoolean(text(bone, "rotation_global", "false"))
                                || Boolean.parseBoolean(
                                        text(bone, "quaternion_interpolation", "false")))
                            throw new IllegalArgumentException("global/quaternion rotation");
                        Map<String, List<Key>> tracks = new HashMap<>();
                        if (bone.get("keyframes") instanceof JsonArray keys)
                            for (var k : keys) {
                                JsonObject frame = k.getAsJsonObject();
                                String channel = text(frame, "channel", "");
                                if (!Set.of("position", "rotation", "scale").contains(channel))
                                    continue;
                                String interp =
                                        text(frame, "interpolation", "linear")
                                                .toLowerCase(Locale.ROOT);
                                if (!Set.of("linear", "step", "catmullrom", "bezier")
                                        .contains(interp))
                                    throw new IllegalArgumentException(interp);
                                var points = frame.getAsJsonArray("data_points");
                                if (points == null || points.isEmpty())
                                    throw new IllegalArgumentException("missing data_points");
                                double time = finite(frame.get("time"), 0);
                                float fallback = channel.equals("scale") ? 1 : 0;
                                tracks.computeIfAbsent(channel, c -> new ArrayList<>())
                                        .add(
                                                new Key(
                                                        time,
                                                        vector(points.get(0), fallback),
                                                        vector(
                                                                points.get(points.size() - 1),
                                                                fallback),
                                                        interp,
                                                        new Handles(
                                                                handle(
                                                                        frame,
                                                                        "bezier_left_time",
                                                                        -.1f),
                                                                handle(
                                                                        frame,
                                                                        "bezier_left_value",
                                                                        0),
                                                                handle(
                                                                        frame,
                                                                        "bezier_right_time",
                                                                        .1f),
                                                                handle(
                                                                        frame,
                                                                        "bezier_right_value",
                                                                        0))));
                                length = Math.max(length, time);
                            }
                        tracks.values()
                                .forEach(list -> list.sort(Comparator.comparingDouble(Key::time)));
                        Bone track = new Bone(tracks);
                        bones.put(item.getKey(), track);
                        bones.putIfAbsent(text(bone, "name", item.getKey()), track);
                    }
                if (bones.values().stream().noneMatch(b -> !b.tracks.isEmpty()))
                    error = "no bone transform channels";
            } catch (RuntimeException e) {
                error = e.getMessage() == null ? "invalid keyframe" : e.getMessage();
            }
            result.add(new BbAnimation(id, name, Math.max(length, 0), bones, error));
        }
        return List.copyOf(result);
    }

    private static Vector3f vector(JsonElement element, float fallback) {
        JsonObject p = element.getAsJsonObject();
        return new Vector3f(
                finite(p.get("x"), fallback),
                finite(p.get("y"), fallback),
                finite(p.get("z"), fallback));
    }

    private static float finite(JsonElement e, float fallback) {
        if (e == null) return fallback;
        float value = e.getAsFloat();
        if (!Float.isFinite(value)) throw new IllegalArgumentException("non-finite keyframe");
        return value;
    }

    private static String text(JsonObject obj, String key, String fallback) {
        return obj.get(key) instanceof JsonPrimitive p ? p.getAsString() : fallback;
    }
}
