package jp.omiyalab.trainlighting.vehiclepack;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.regex.Pattern;

/** Object zero is the exact manifest. The remaining objects follow the manifest's unit order. */
record PackIndex(List<Asset> assets) {
    static final int MAX_MANIFEST = 1024 * 1024;
    static final int MAX_BLUEPRINT = 80 * 1024 * 1024;
    static final int MAX_UNITS = 64;
    private static final Pattern HASH = Pattern.compile("[0-9a-f]{64}");
    static final int MAX_TOTAL = 512 * 1024 * 1024;

    record Asset(String hash, int size) {
        Asset {
            if (!isHash(hash) || size <= 0 || size > MAX_BLUEPRINT)
                throw new IllegalArgumentException("资源摘要或尺寸无效");
        }
    }

    PackIndex {
        assets = List.copyOf(assets);
        if (assets.size() < 2 || assets.size() > MAX_UNITS + 1 || assets.getFirst().size() > MAX_MANIFEST
                || assets.stream().mapToLong(Asset::size).sum() > MAX_TOTAL)
            throw new IllegalArgumentException("整车运行档案超限");
    }

    static boolean isHash(String value) {
        return value != null && HASH.matcher(value).matches();
    }

    String hash() {
        return assets.getFirst().hash();
    }

    String prefix() {
        return hash().substring(0, 12);
    }

    byte[] encode() throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var out = new DataOutputStream(bytes)) {
            out.writeByte(assets.size());
            for (var asset : assets) {
                out.write(HexFormat.of().parseHex(asset.hash()));
                out.writeInt(asset.size());
            }
        }
        return bytes.toByteArray();
    }

    static PackIndex decode(byte[] data) throws IOException {
        try (var input = new DataInputStream(new ByteArrayInputStream(data))) {
            int count = input.readUnsignedByte();
            if (data.length != 1 + count * 36 || count < 2 || count > MAX_UNITS + 1)
                throw new IOException("整车索引尺寸无效");
            List<Asset> assets = new ArrayList<>();
            for (int i = 0; i < count; i++)
                assets.add(new Asset(HexFormat.of().formatHex(input.readNBytes(32)), input.readInt()));
            return new PackIndex(assets);
        }
    }

    record Manifest(String id, String revision, List<String> units, List<String> requires) {
        String label() {
            return id + " " + revision;
        }

        static Manifest read(Path path) throws IOException {
            if (Files.size(path) > MAX_MANIFEST) throw new IOException("清单超过 1 MiB");
            try {
                var json = JsonParser.parseString(Files.readString(path)).getAsJsonObject();
                if (!"omiya-vehicle".equals(text(json, "format")) || !"1".equals(json.get("version").toString()))
                    throw new IOException("不支持的整车格式或版本");
                var id = text(json, "id");
                var revision = text(json, "revision");
                if (!id.matches("[a-z0-9._-]{1,96}") || revision.length() > 96)
                    throw new IOException("车型 ID 或版本无效");
                var files = json.getAsJsonObject("files");
                for (var entry : files.entrySet()) {
                    String name = entry.getKey();
                    if (name.length() > 512 || name.contains("\\") || name.contains(":")
                            || Arrays.stream(name.split("/", -1)).anyMatch(s -> s.isBlank() || s.equals(".") || s.equals(".."))
                            || !isHash(entry.getValue().getAsString()))
                        throw new IOException("清单文件路径或摘要无效");
                }
                var units = new ArrayList<String>();
                Set<String> unique = new HashSet<>();
                for (var element : json.getAsJsonArray("units")) {
                    var unit = element.getAsJsonObject();
                    String name = text(unit, "id");
                    if (name.length() > 120 || name.matches(".*[\\\\/:*?\"<>|].*") || name.equals(".") || name.equals("..")
                            || !unique.add(name.toLowerCase(Locale.ROOT)))
                        throw new IOException("单元名称重复或无效");
                    if (!files.has(text(unit, "model")) || !files.has(text(unit, "layout")))
                        throw new IOException(name + " 缺少模型或装配表引用");
                    if (unit.has("z") && !(Math.abs(unit.get("z").getAsDouble()) <= 4096))
                        throw new IOException(name + " 坐标超限");
                    units.add(name);
                }
                if (units.isEmpty() || units.size() > MAX_UNITS) throw new IOException("单元数量须为 1–64");
                var requires = new ArrayList<String>();
                if (json.has("requires")) {
                    for (var item : json.getAsJsonArray("requires")) {
                        String mod = item.getAsString();
                        if (!mod.matches("[a-z0-9_]{1,64}")) throw new IOException("模组依赖名无效");
                        requires.add(mod);
                    }
                }
                return new Manifest(id, revision, List.copyOf(units), List.copyOf(requires));
            } catch (RuntimeException | StackOverflowError e) {
                throw new IOException("清单 JSON 无效", e);
            }
        }

        private static String text(JsonObject object, String key) throws IOException {
            if (!object.has(key) || !object.getAsJsonPrimitive(key).isString())
                throw new IOException("清单缺少 " + key);
            String value = object.get(key).getAsString();
            if (value.isBlank() || value.chars().anyMatch(Character::isISOControl))
                throw new IOException("无效清单字段 " + key);
            return value;
        }
    }
}
