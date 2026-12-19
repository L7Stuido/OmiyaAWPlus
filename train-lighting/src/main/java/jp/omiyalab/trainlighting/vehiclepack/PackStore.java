package jp.omiyalab.trainlighting.vehiclepack;

import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;

import static java.nio.file.StandardCopyOption.ATOMIC_MOVE;
import static java.nio.file.StandardCopyOption.REPLACE_EXISTING;

/** Immutable objects can survive an interrupted upload. Only the final index makes a vehicle visible. */
record PackStore(Path root) {
    private static MessageDigest digest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new AssertionError(e);
        }
    }

    Path object(PackIndex.Asset asset) {
        return root.resolve("objects").resolve(asset.hash());
    }

    private static String hash(Path file) throws IOException {
        var digest = digest();
        try (var in = Files.newInputStream(file)) {
            byte[] buffer = new byte[64 * 1024];
            int size;
            while ((size = in.read(buffer)) != -1) digest.update(buffer, 0, size);
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    private static boolean matches(Path file, PackIndex.Asset asset) throws IOException {
        return Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)
                && Files.size(file) == asset.size() && hash(file).equals(asset.hash());
    }

    PackIndex prepare(Path root) throws IOException {
        var manifest = root.resolve("manifest.json");
        var assets = new ArrayList<PackIndex.Asset>();
        assets.add(copyObject(manifest, PackIndex.MAX_MANIFEST));
        var parsed = PackIndex.Manifest.read(object(assets.getFirst()));
        Path blueprints = root.resolveSibling("blueprints");
        long total = assets.getFirst().size();
        for (var name : parsed.units()) {
            Path source = blueprints.resolve(name + ".nbt");
            total += Files.size(source);
            if (total > PackIndex.MAX_TOTAL) throw new IOException("运行档案超过 512 MiB");
            assets.add(copyObject(source, PackIndex.MAX_BLUEPRINT));
        }
        return new PackIndex(assets);
    }

    private PackIndex.Asset copyObject(Path source, int limit) throws IOException {
        if (!Files.isRegularFile(source, LinkOption.NOFOLLOW_LINKS) || Files.size(source) > limit)
            throw new IOException("资源缺失或超限 " + source.getFileName());
        var asset = new PackIndex.Asset(hash(source), Math.toIntExact(Files.size(source)));
        if (!matches(object(asset), asset)) {
            try (var incoming = begin(asset); var input = Files.newInputStream(source)) {
                input.transferTo(incoming.output);
                incoming.finish();
            }
        }
        return asset;
    }

    List<Integer> missing(PackIndex index) throws IOException {
        List<Integer> result = new ArrayList<>();
        for (int i = 0; i < index.assets().size(); i++) {
            var asset = index.assets().get(i);
            if (!matches(object(asset), asset)) result.add(i);
        }
        return result;
    }

    Incoming begin(PackIndex.Asset asset) throws IOException {
        return new Incoming(asset, object(asset));
    }

    static final class Incoming implements AutoCloseable {
        private final PackIndex.Asset asset;
        private final Path destination;
        private final Path temporary;
        private final MessageDigest digest = digest();
        private final OutputStream output;
        private int offset;

        private Incoming(PackIndex.Asset asset, Path destination) throws IOException {
            this.asset = asset;
            this.destination = destination;
            temporary = Files.createTempFile(Files.createDirectories(destination.getParent()), "upload-", ".part");
            output = new java.security.DigestOutputStream(Files.newOutputStream(temporary), digest);
        }

        int offset() {
            return offset;
        }

        boolean accept(int start, byte[] data) throws IOException {
            if (offset != start || data.length == 0 || data.length > asset.size() - offset)
                throw new IOException("资源分片顺序或长度错误");
            output.write(data);
            offset += data.length;
            if (offset != asset.size()) return false;
            finish();
            return true;
        }

        private void finish() throws IOException {
            output.close();
            if (Files.size(temporary) != asset.size() || !HexFormat.of().formatHex(digest.digest()).equals(asset.hash()))
                throw new IOException("SHA-256 校验失败 " + asset.hash());
            Files.move(temporary, destination, ATOMIC_MOVE, REPLACE_EXISTING);
        }

        @Override public void close() throws IOException {
            try {
                output.close();
            } finally {
                Files.deleteIfExists(temporary);
            }
        }
    }

    Path published() {
        return root.resolve("published");
    }

    PackIndex read(String hash) throws IOException {
        if (!PackIndex.isHash(hash)) throw new IOException("无效清单哈希");
        var path = published().resolve(hash).resolve("index.bin");
        if (Files.size(path) > 4096) throw new IOException("索引超限");
        var index = PackIndex.decode(Files.readAllBytes(path));
        if (!index.hash().equals(hash)) throw new IOException("索引版本不符");
        return index;
    }

    /** The server calls this after validation and the final permission check, on its own thread. */
    void commit(PackIndex index) throws IOException {
        var directory = Files.createDirectories(published().resolve(index.hash()));
        var tmp = Files.createTempFile(directory, ".index-", ".part");
        try {
            Files.write(tmp, index.encode());
            Files.move(tmp, directory.resolve("index.bin"), ATOMIC_MOVE, REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    List<Path> blueprints(PackIndex index) {
        return index.assets().stream().skip(1).map(this::object).toList();
    }

    /** Copy, never link editable Sable library entries back to the immutable cache. */
    void install(Path library, PackIndex index, PackIndex.Manifest manifest) throws IOException {
        Files.createDirectories(library);
        var created = new ArrayList<Path>();
        var staged = new LinkedHashMap<Path, Path>();
        try {
            for (int i = 0; i < manifest.units().size(); i++) {
                var asset = index.assets().get(i + 1);
                String name = manifest.units().get(i).replaceAll("[^\\p{L}\\p{N}_-]", "_");
                if (name.length() > 48) name = name.substring(0, 48);
                String file = "omiya-" + index.prefix() + "-" + (i + 1) + "-" + name + ".nbt";
                var target = library.resolve(file);
                if (matches(target, asset)) continue;
                if (Files.exists(target)) throw new IOException("蓝图文件名冲突 " + file);
                var tmp = Files.createTempFile(library, ".omiya-", ".part");
                staged.put(tmp, target);
                Files.copy(object(asset), tmp, REPLACE_EXISTING);
                if (!matches(tmp, asset)) throw new IOException("写入蓝图库校验失败 " + file);
            }
            for (var pair : staged.entrySet()) {
                Files.move(pair.getKey(), pair.getValue());
                created.add(pair.getValue());
            }
        } catch (IOException e) {
            for (Path path : created) Files.deleteIfExists(path);
            throw e;
        } finally {
            for (Path path : staged.keySet()) Files.deleteIfExists(path);
        }
    }
}
