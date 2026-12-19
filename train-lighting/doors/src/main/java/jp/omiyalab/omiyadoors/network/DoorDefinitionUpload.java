package jp.omiyalab.omiyadoors.network;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import jp.omiyalab.omiyadoors.animation.DoorDefinition;
import jp.omiyalab.omiyadoors.animation.ModelPayload;
import jp.omiyalab.omiyadoors.asset.DoorAssetStore;
import jp.omiyalab.omiyadoors.block.ConfigurableDoorBlockEntity;
import jp.omiyalab.omiyadoors.block.DoorRange;
import jp.omiyalab.omiyadoors.block.CollisionSide;
import jp.omiyalab.omiyadoors.block.OmiyaDoorContent;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;

import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;

/** Splits large door definitions across several packets for multiplayer. */
public final class DoorDefinitionUpload {
    public static final int CHUNK_BYTES = 28 * 1024;
    // Keep the aggregate independent of the per-model limit and number of attached parts.
    private static final long MAX_TOTAL = 100L * 1024 * 1024;
    private static final Map<UUID, Assembly> ASSEMBLIES = new ConcurrentHashMap<>();
    private static final long ASSEMBLY_TTL_MS = 60_000L;

    private DoorDefinitionUpload() {}

    public static void send(BlockPos pos, DoorDefinition definition) {
        send(pos, definition, CollisionSide.LEGACY, CollisionSide.LEGACY);
    }

    public static void send(BlockPos pos, DoorDefinition definition, CollisionSide expected, CollisionSide requested) {
        if (definition != null) DoorAssetStore.put(definition);
        byte[] bytes = nbtBytes(DoorEditRequest.encode(definition == null ? DoorDefinition.DEFAULT : definition, expected, requested));
        UUID uploadId = UUID.randomUUID();
        int total = Math.max(1, (bytes.length + CHUNK_BYTES - 1) / CHUNK_BYTES);
        for (int i = 0; i < total; i++) {
            int start = i * CHUNK_BYTES;
            int end = Math.min(bytes.length, start + CHUNK_BYTES);
            PacketDistributor.sendToServer(new DoorDefinitionChunkPayload(
                pos, uploadId, i, total, Arrays.copyOfRange(bytes, start, end)));
        }
    }

    public static void accept(ServerPlayer player, DoorDefinitionChunkPayload payload) {
        if (player == null || payload == null) return;
        BlockPos pos = payload.pos();
        if (!DoorRange.canEdit(player, pos)
            || !player.level().getBlockState(pos).is(OmiyaDoorContent.CONFIGURABLE_DOOR.get())
            || !(player.level().getBlockEntity(pos) instanceof ConfigurableDoorBlockEntity door)) {
            player.displayClientMessage(Component.translatable("message.omiyadoors.door_unavailable"), true);
            return;
        }
        pruneStale();
        UUID key = payload.uploadId();
        Assembly assembly = ASSEMBLIES.computeIfAbsent(key, id -> new Assembly(player.getUUID(), pos, payload.total()));
        if (!assembly.owner.equals(player.getUUID())) return;
        if (!assembly.pos.equals(pos) || assembly.total != payload.total() || payload.index() < 0
            || payload.index() >= assembly.total) {
            ASSEMBLIES.remove(key);
            return;
        }
        assembly.chunks.set(payload.index(), payload.data() == null ? new byte[0] : payload.data());
        if (!assembly.complete()) return;
        ASSEMBLIES.remove(key);
        try {
            byte[] joined = assembly.join();
            if (joined.length > MAX_TOTAL) {
                player.displayClientMessage(Component.translatable("message.omiyadoors.invalid_definition"), true);
                return;
            }
            CompoundTag tag = NbtIo.readCompressed(new java.io.ByteArrayInputStream(joined),
                NbtAccounter.create(MAX_TOTAL + 256L * 1024L));
            DoorEditRequest.apply(player, pos, tag);
        } catch (Exception exception) {
            player.displayClientMessage(Component.translatable("message.omiyadoors.invalid_definition"), true);
        }
    }

    private static void pruneStale() {
        long now = System.currentTimeMillis();
        ASSEMBLIES.entrySet().removeIf(entry -> now - entry.getValue().createdAt > ASSEMBLY_TTL_MS);
    }

    private static byte[] nbtBytes(CompoundTag tag) {
        try {
            java.io.ByteArrayOutputStream output = new java.io.ByteArrayOutputStream();
            NbtIo.writeCompressed(tag, output);
            return output.toByteArray();
        } catch (Exception exception) {
            return new byte[0];
        }
    }

    private static final class Assembly {
        private final UUID owner;
        private final BlockPos pos;
        private final int total;
        private final List<byte[]> chunks;
        private final long createdAt = System.currentTimeMillis();

        private Assembly(UUID owner, BlockPos pos, int total) {
            this.owner = owner;
            this.pos = pos.immutable();
            this.total = Math.clamp(total, 1, Math.ceilDiv((int) MAX_TOTAL, CHUNK_BYTES));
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
