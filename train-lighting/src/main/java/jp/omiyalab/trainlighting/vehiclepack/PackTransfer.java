package jp.omiyalab.trainlighting.vehiclepack;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.util.ArrayDeque;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.function.Consumer;

import static jp.omiyalab.trainlighting.vehiclepack.PackMessage.CHUNK;
import static jp.omiyalab.trainlighting.vehiclepack.PackMessage.Op;

/** One bounded sliding window in each direction. Heavy hashing and decode work runs off the game thread. */
final class PackTransfer implements AutoCloseable {
    static final Logger LOG = LoggerFactory.getLogger("VehiclePack");
    static final ExecutorService WORKER = Executors.newSingleThreadExecutor(runnable ->
            Thread.ofPlatform().daemon().name("VehiclePack IO").unstarted(runnable));
    private static final int WINDOW = CHUNK * 32;
    private static final int PER_TICK = 8;
    final UUID id;
    final PackIndex index;
    private final PackStore store;
    private final Consumer<PackMessage> send;
    private ArrayDeque<Integer> missing;
    private PackStore.Incoming incoming;
    private PackMessage request;
    private int sent;
    private int idle;
    private int bytes;

    PackTransfer(UUID id, PackIndex index, PackStore store, Consumer<PackMessage> send) {
        this.id = id;
        this.index = index;
        this.store = store;
        this.send = send;
    }

    boolean matches(PackMessage message) {
        return id.equals(message.transfer()) && index.hash().equals(message.hash());
    }

    int bytes() {
        return bytes;
    }

    void request(PackMessage message) throws IOException {
        if (!matches(message) || request != null || message.file() < 0 || message.file() >= index.assets().size()
                || message.offset() < 0 || message.offset() % WINDOW != 0
                || message.offset() >= index.assets().get(message.file()).size())
            throw new IOException("无效资源请求");
        request = message;
        sent = 0;
        idle = 0;
    }

    /** Returns true when the requested window has been sent. */
    boolean tick() throws IOException {
        if (++idle > 2400) throw new IOException("传输超时，请重试");
        if (request == null) return false;
        var asset = index.assets().get(request.file());
        try (var in = new RandomAccessFile(store.object(asset).toFile(), "r")) {
            in.seek(request.offset() + sent);
            for (int i = 0; i < PER_TICK; i++) {
                int offset = request.offset() + sent;
                byte[] data = new byte[Math.min(CHUNK, asset.size() - offset)];
                in.readFully(data);
                send.accept(new PackMessage(Op.CHUNK, id, index.hash(), request.file(), offset, "", data));
                sent += data.length;
                bytes += data.length;
                if (sent == WINDOW || offset + data.length == asset.size()) {
                    request = null;
                    return true;
                }
            }
        }
        return false;
    }

    CompletableFuture<java.util.List<Integer>> checkCache() {
        return CompletableFuture.supplyAsync(() -> {
            try {
                return store.missing(index);
            } catch (IOException e) {
                throw new CompletionException(e);
            }
        }, WORKER);
    }

    /** Returns true if all requested objects have arrived, or were already cached. */
    boolean start(java.util.List<Integer> absent) throws IOException {
        missing = new ArrayDeque<>(absent);
        LOG.info("cache sha256={} missing={} objects={}", index.hash(), absent.size(), index.assets().size());
        return next();
    }

    private boolean next() throws IOException {
        if (missing.isEmpty()) return true;
        incoming = store.begin(index.assets().get(missing.getFirst()));
        ask();
        return false;
    }

    private void ask() {
        idle = 0;
        send.accept(new PackMessage(Op.NEED, id, index.hash(), missing.getFirst(), incoming.offset(), "", new byte[0]));
    }

    boolean accept(PackMessage message) throws IOException {
        if (!matches(message) || incoming == null || message.file() != missing.getFirst())
            throw new IOException("资源事务不匹配");
        var asset = index.assets().get(message.file());
        if (message.data().length != Math.min(CHUNK, asset.size() - incoming.offset()))
            throw new IOException("资源分片长度无效");
        idle = 0;
        bytes += message.data().length;
        if (incoming.accept(message.offset(), message.data())) {
            incoming.close();
            incoming = null;
            missing.removeFirst();
            return next();
        }
        if (incoming.offset() % WINDOW == 0) ask();
        return false;
    }

    @Override public void close() {
        if (incoming == null) return;
        try {
            incoming.close();
        } catch (IOException e) {
            LOG.warn("无法清理整车分片 {}", index.hash(), e);
        }
        incoming = null;
    }
}
