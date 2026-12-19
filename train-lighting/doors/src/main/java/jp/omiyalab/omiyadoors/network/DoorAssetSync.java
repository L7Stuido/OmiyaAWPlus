package jp.omiyalab.omiyadoors.network;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import jp.omiyalab.omiyadoors.animation.ContentHash;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;

public final class DoorAssetSync {
    public static final int CHUNK_BYTES = DoorDefinitionUpload.CHUNK_BYTES;
    private static final Map<UUID, Assembly> ASSEMBLIES = new ConcurrentHashMap<>();
    private static final Map<String, Long> LAST_REQUEST = new ConcurrentHashMap<>();
    private static final long REQUEST_COOLDOWN_MS = 8_000L;
    private static final long ASSEMBLY_TTL_MS = 60_000L;

    private DoorAssetSync() {}

    public static void request(BlockPos pos, List<String> hashes) {
        if (pos == null || hashes == null || hashes.isEmpty()) return;
        long now = System.currentTimeMillis();
        List<String> needed = new ArrayList<>();
        for (String hash : hashes) {
            if (!ContentHash.valid(hash)) continue;
            Long last = LAST_REQUEST.get(hash);
            if (last != null && now - last < REQUEST_COOLDOWN_MS) continue;
            LAST_REQUEST.put(hash, now);
            needed.add(hash);
        }
        if (needed.isEmpty()) return;
        PacketDistributor.sendToServer(new DoorAssetRequestPayload(pos, needed));
    }

    public static void serve(ServerPlayer player, DoorAssetRequestPayload payload) {
        if (player == null || payload == null) return;
        for (String hash : payload.hashes()) {
            byte[] data = DoorAssetIndex.get(hash);
            if (data == null || data.length == 0) continue;
            UUID transferId = UUID.randomUUID();
            int total = Math.max(1, (data.length + CHUNK_BYTES - 1) / CHUNK_BYTES);
            for (int i = 0; i < total; i++) {
                int start = i * CHUNK_BYTES;
                int end = Math.min(data.length, start + CHUNK_BYTES);
                PacketDistributor.sendToPlayer(player, new DoorAssetChunkPayload(
                    payload.pos(), hash, transferId, i, total, Arrays.copyOfRange(data, start, end)));
            }
        }
    }

    public static byte[] assemble(DoorAssetChunkPayload payload) {
        if (payload == null || !ContentHash.valid(payload.hash())) return null;
        prune();
        UUID key = payload.transferId();
        Assembly assembly = ASSEMBLIES.computeIfAbsent(key,
            id -> new Assembly(payload.hash(), payload.total()));
        if (!assembly.hash.equals(payload.hash()) || assembly.total != payload.total()
            || payload.index() < 0 || payload.index() >= assembly.total) {
            ASSEMBLIES.remove(key);
            return null;
        }
        assembly.chunks.set(payload.index(), payload.data() == null ? new byte[0] : payload.data());
        if (!assembly.complete()) return null;
        ASSEMBLIES.remove(key);
        return assembly.join();
    }

    private static void prune() {
        long now = System.currentTimeMillis();
        ASSEMBLIES.entrySet().removeIf(entry -> now - entry.getValue().createdAt > ASSEMBLY_TTL_MS);
        LAST_REQUEST.entrySet().removeIf(entry -> now - entry.getValue() > ASSEMBLY_TTL_MS);
    }

    private static final class Assembly {
        private final String hash;
        private final int total;
        private final List<byte[]> chunks;
        private final long createdAt = System.currentTimeMillis();

        private Assembly(String hash, int total) {
            this.hash = hash;
            int limit = jp.omiyalab.omiyadoors.animation.ModelPayload.MAX_COMPRESSED_BYTES;
            this.total = Math.clamp(total, 1, Math.ceilDiv(limit, CHUNK_BYTES));
            this.chunks = new ArrayList<>(java.util.Collections.nCopies(this.total, null));
        }

        private boolean complete() {
            for (byte[] chunk : chunks) if (chunk == null) return false;
            return true;
        }

        private byte[] join() {
            int size = 0;
            for (byte[] chunk : chunks) size += chunk.length;
            byte[] joined = new byte[size];
            int offset = 0;
            for (byte[] chunk : chunks) {
                System.arraycopy(chunk, 0, joined, offset, chunk.length);
                offset += chunk.length;
            }
            return joined;
        }
    }
}
