package jp.omiyalab.trainlighting.assembly;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.neoforged.fml.ModList;

import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import java.util.zip.ZipFile;

/** Files are extracted only into a private, newly created transaction directory. */
record VehicleArchive(String id, String revision, String name, String hash, List<Unit> units, Set<String> files) {
    record Unit(String id, String model, String layout, double z, boolean flip) {}
    private static final long MIB = 1024L * 1024;

    static VehicleArchive unpack(Path zip, Path root) throws IOException {
        if (Files.size(zip)>520*MIB) throw new IOException("整车压缩包过大");
        try (var archive = new ZipFile(zip.toFile())) {
            if (archive.size()>8192) throw new IOException("整车文件数量超限");
            var files = new LinkedHashMap<String,String>();
            var names = new TreeSet<String>(String.CASE_INSENSITIVE_ORDER);
            long remaining = 512*MIB;
            for (var entry : Collections.list(archive.entries())) {
                var key = entry.getName();
                if (entry.isDirectory()) {
                    checkPath(key.substring(0,key.length()-1));
                    continue;
                }
                checkPath(key);
                if (!names.add(key)) throw new IOException("重复文件 "+key);
                long limit = key.equals("manifest.json") ? MIB : 50*MIB;
                if (entry.getSize()<0 || entry.getSize()>Math.min(limit,remaining))
                    throw new IOException("资源超限 "+key);
                Path target = root.resolve(key);
                Files.createDirectories(target.getParent());
                try (var in = archive.getInputStream(entry);
                     var out = Files.newOutputStream(target,StandardOpenOption.CREATE_NEW)) {
                    files.put(key,digest(in,out,entry.getSize()));
                }
                remaining -= entry.getSize();
            }
            String hash = files.remove("manifest.json");
            if (hash == null) throw new IOException("ZIP 根目录缺少 manifest.json");
            var manifest = JsonParser.parseString(Files.readString(root.resolve("manifest.json"))).getAsJsonObject();
            if (!"omiya-vehicle".equals(text(manifest,"format")) || !"1".equals(manifest.get("version").toString()))
                throw new IOException("不支持的整车工程版本");
            String id = text(manifest,"id");
            String revision = text(manifest,"revision");
            if (!id.matches("[a-z0-9._-]{1,96}") || revision.length()>96) throw new IOException("车型或版本无效");
            var expected = manifest.getAsJsonObject("files");
            for (var item : expected.entrySet()) {
                String key = item.getKey();
                if (!files.containsKey(key)) throw new IOException("缺少资源 "+key);
                if (!files.get(key).equals(item.getValue().getAsString())) throw new IOException("SHA-256 不匹配 "+key);
            }
            for (String key : files.keySet()) {
                if (!expected.has(key)) throw new IOException("清单未登记 "+key);
                if (!allowed(key)) throw new IOException("不支持的资源 "+key);
            }
            if (manifest.has("requires")) for (var dep : manifest.getAsJsonArray("requires")) {
                String mod = dep.getAsString();
                if (!ModList.get().isLoaded(mod)) throw new IOException("需要模组 "+mod);
            }
            List<Unit> units = new ArrayList<>();
            var ids = new TreeSet<String>(String.CASE_INSENSITIVE_ORDER);
            for (var item : manifest.getAsJsonArray("units")) {
                var data = item.getAsJsonObject();
                String unit = text(data,"id");
                String model = text(data,"model");
                String layout = text(data,"layout");
                checkPath(unit);
                if (unit.contains("/") || !ids.add(unit) || unit.length()>120)
                    throw new IOException("重复或无效的单元名 "+unit);
                if (!files.containsKey(model) || !model.endsWith(".bbmodel") ||
                        !files.containsKey(layout) || !layout.endsWith(".json"))
                    throw new IOException(unit+" 模型或装配表路径无效");
                double z = data.has("z") ? data.get("z").getAsDouble() : 0;
                if (!Double.isFinite(z) || Math.abs(z)>4096) throw new IOException(unit+" 装车点越界");
                units.add(new Unit(unit,model,layout,z,data.has("flip") && data.get("flip").getAsBoolean()));
            }
            if (units.isEmpty() || units.size()>64) throw new IOException("单元数量须为 1–64");
            return new VehicleArchive(id,revision,manifest.has("name")?text(manifest,"name"):id,hash,
                    List.copyOf(units),Set.copyOf(files.keySet()));
        } catch (RuntimeException e) {
            throw new IOException("ZIP 或清单结构无效 "+e.getMessage(),e);
        }
    }

    private static boolean allowed(String key) {
        if (key.startsWith("sounds/")) return key.toLowerCase(Locale.ROOT).endsWith(".ogg");
        if (key.startsWith("config/omiya_assembly/"))
            return key.endsWith(".json") || key.endsWith(".bbmodel") || key.endsWith(".png");
        return (key.startsWith("armourers_workshop/model-imports/") || key.startsWith("config/omiya_simurail/models/"))
                && (key.endsWith(".bbmodel") || key.endsWith(".png"));
    }

    private static void checkPath(String path) throws IOException {
        if (path.length()>512 || path.matches(".*[\\\\:*?\"<>|].*")) throw new IOException("无效路径 "+path);
        for (String part : path.split("/",-1)) {
            if (part.isBlank() || part.endsWith(".") || part.endsWith(" ") || part.chars().anyMatch(Character::isISOControl)
                    || part.matches("(?i)(con|prn|aux|nul|com[1-9]|lpt[1-9])(\\..*)?"))
                throw new IOException("无效文件名 "+path);
        }
    }

    private static String text(JsonObject object,String key) throws IOException {
        var value = object.get(key);
        if (value==null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString() || value.getAsString().isBlank())
            throw new IOException("清单缺少 "+key);
        return value.getAsString();
    }

    static String sha(Path path) throws IOException {
        try (var in = Files.newInputStream(path)) {
            return digest(in,OutputStream.nullOutputStream(),Files.size(path));
        }
    }

    private static String digest(InputStream in, OutputStream out, long remaining) throws IOException {
        MessageDigest digest;
        try { digest=MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException e) { throw new AssertionError(e); }
        byte[] buffer=new byte[32768];
        for (int n;(n=in.read(buffer))!=-1;) {
            remaining -= n;
            if (remaining<0) throw new IOException("资源超出声明大小");
            digest.update(buffer,0,n);
            out.write(buffer,0,n);
        }
        if (remaining!=0) throw new IOException("资源不完整");
        return HexFormat.of().formatHex(digest.digest());
    }
}
