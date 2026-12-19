package jp.omiyalab.trainlighting.vehiclepack;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/** Standalone regression test using the same transfer and disk operations as the play channel. */
public final class PackTransferTest {
    private static void check(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
    }

    private interface IoOperation { void run() throws IOException; }

    private static void reject(IoOperation action, String label) {
        try {
            action.run();
            throw new AssertionError("accepted " + label);
        } catch (IOException expected) {
            // Rejection must not create a visible publication.
        }
    }

    private static int transfer(PackStore source, PackStore target, PackIndex index, boolean interrupt) throws Exception {
        UUID id = UUID.randomUUID();
        var requests = new ArrayDeque<PackMessage>();
        var chunks = new ArrayDeque<PackMessage>();
        try (var receiver = new PackTransfer(id, index, target, requests::addLast);
             var sender = new PackTransfer(id, index, source, chunks::addLast)) {
            boolean done = receiver.start(receiver.checkCache().get());
            while (!done) {
                var request = requests.removeFirst();
                sender.request(request);
                while (!sender.tick()) {
                    check(chunks.size() <= 32, "window overflow");
                }
                while (!chunks.isEmpty()) {
                    var packet = chunks.removeFirst();
                    done = receiver.accept(packet);
                    if (interrupt && packet.file() == 1) return receiver.bytes();
                }
            }
            check(requests.isEmpty(), "unexpected outstanding request");
            return receiver.bytes();
        }
    }

    private static void run(Path work) throws Exception {
        var source = new PackStore(work.resolve("publisher"));
        var server = new PackStore(work.resolve("server"));
        var client = new PackStore(work.resolve("observer"));
        var root = Files.createDirectories(work.resolve("project/source"));
        var blueprints = Files.createDirectories(root.resolveSibling("blueprints"));
        var manifest = root.resolve("manifest.json");
        var json = """
                {"format":"omiya-vehicle","version":1,"id":"jnr.test","revision":"1.0",
                 "units":[{"id":"先頭","model":"train.bbmodel","layout":"layout.json"},
                          {"id":"客车","model":"train.bbmodel","layout":"layout.json"}],
                 "files":{"train.bbmodel":"%s","layout.json":"%s"}}
                """.formatted("a".repeat(64), "b".repeat(64));
        Files.writeString(manifest, json);
        byte[] large = new byte[PackMessage.CHUNK * 65 + 1];
        new Random(42).nextBytes(large);
        Files.write(blueprints.resolve("先頭.nbt"), large);
        Files.write(blueprints.resolve("客车.nbt"), new byte[PackMessage.CHUNK]);

        var v1 = source.prepare(root);
        check(PackIndex.decode(v1.encode()).equals(v1), "index round trip");
        reject(() -> PackIndex.decode(new byte[] {2, 0, 1}), "truncated index");
        reject(() -> server.read("../server"), "unsafe published path");
        Files.writeString(manifest, json.replace("先頭", "../escape"));
        reject(() -> source.prepare(root), "unsafe unit");
        Files.writeString(manifest, json);

        transfer(source, server, v1, true);
        reject(() -> server.read(v1.hash()), "partial publication");
        check(server.missing(v1).equals(List.of(1, 2)), "failed to resume after manifest");
        try (var files = Files.list(server.root().resolve("objects"))) {
            check(files.noneMatch(p -> p.toString().endsWith(".part")), "unfinished temporary file");
        }
        var asset = v1.assets().get(2);
        try (var incoming = server.begin(asset)) {
            reject(() -> incoming.accept(1, new byte[2]), "out-of-order chunk");
            byte[] invalid = new byte[asset.size()];
            invalid[0] = 1;
            reject(() -> incoming.accept(0, invalid), "invalid object hash");
        }
        check(transfer(source, server, v1, false) == large.length + asset.size(), "resume bytes");
        server.commit(v1);
        var restarted = new PackStore(server.root());
        check(restarted.read(v1.hash()).equals(v1), "restart");
        int full = v1.assets().stream().mapToInt(PackIndex.Asset::size).sum();
        check(transfer(restarted, client, v1, false) == full, "late join");
        client.commit(v1);
        check(transfer(server, client, v1, false) == 0, "cache miss on reconnect");
        Files.write(client.object(asset), new byte[] {1});
        check(transfer(server, client, v1, false) == asset.size(), "cache repair");

        Files.writeString(manifest, json.replace("1.0", "1.1"));
        var v2 = source.prepare(root);
        check(transfer(source, server, v2, false) == Files.size(manifest), "deduplicated objects");
        server.commit(v2);
        check(server.read(v1.hash()).equals(v1) && server.read(v2.hash()).equals(v2), "coexisting revisions");

        var library = Files.createDirectories(work.resolve("Sable-Schematics"));
        var first = library.resolve("omiya-" + v1.prefix() + "-1-先頭.nbt");
        var second = library.resolve("omiya-" + v1.prefix() + "-2-客车.nbt");
        Files.writeString(second, "existing");
        var parsed = PackIndex.Manifest.read(client.object(v1.assets().getFirst()));
        reject(() -> client.install(library, v1, parsed), "overwriting blueprint");
        check(!Files.exists(first) && Files.readString(second).equals("existing"), "partial library change");
        Files.delete(second);
        client.install(library, v1, parsed);
        client.install(library, v1, parsed);
        check(Files.mismatch(first, blueprints.resolve("先頭.nbt")) == -1, "library import");
        Files.writeString(second, "edited");
        check(client.missing(v1).isEmpty(), "cache changed when library was edited");
        System.out.println("PASS transfer, resume, integrity, restart, cache, versions, installation; full bytes=" + full);
    }

    public static void main(String[] args) throws Exception {
        Path work = Files.createTempDirectory("vehicle-pack-test-");
        try {
            run(work);
        } finally {
            try (var paths = Files.walk(work)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
            }
        }
    }
}
