package moe.plushie.armourers_workshop.omiya.transfer;

import moe.plushie.armourers_workshop.builder.network.AdvancedImportPacket;
import moe.plushie.armourers_workshop.core.skin.Skin;
import moe.plushie.armourers_workshop.core.skin.SkinLoader;
import moe.plushie.armourers_workshop.core.skin.door.IntegratedDoorCatalog;
import moe.plushie.armourers_workshop.init.ModConfig;
import moe.plushie.armourers_workshop.init.ModConstants;
import moe.plushie.armourers_workshop.init.ModLog;
import net.minecraft.core.BlockPos;
import net.minecraft.network.Connection;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.Util;
import net.minecraft.world.entity.player.Player;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.registration.NetworkRegistry;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

@EventBusSubscriber(modid = ModConstants.MOD_ID)
public final class ModelTransfers {
    static final long TIMEOUT = TimeUnit.SECONDS.toNanos(60);
    private static final long RETRY = TimeUnit.SECONDS.toNanos(4);
    private static final Map<Connection, Peer> SERVER = new HashMap<>();
    private static final int MAX_SESSIONS = 4;
    private static long serverIncomingBytes;
    private ModelTransfers() {}

    static int limit() { return Math.max(1, Math.min(1000, ModConfig.Common.maxPacketSize)) << 20; }
    static String message(Throwable error) {
        if (error == null) return "模型传输失败";
        String text = error.getMessage();
        if (text == null || text.isBlank()) return "模型传输失败";
        return text.substring(0, Math.min(150, text.length()));
    }

    public static boolean download(ServerPlayer player, String identifier, Skin skin) {
        if (skin == null || identifier.length() > 1024 || !NetworkRegistry.hasChannel(player.connection, ModelFrame.TYPE.id())) return false;
        if (skin.properties().get(IntegratedDoorCatalog.CONFIG) == null && IntegratedDoorCatalog.from(skin).isEmpty()) return false;
        player.getServer().execute(() -> {
            if (player.connection.getConnection().isConnected()) server(player).send(BlockPos.ZERO, identifier, skin);
        });
        return true;
    }

    private static Peer server(ServerPlayer player) {
        return SERVER.computeIfAbsent(player.connection.getConnection(), ignored ->
            new Peer(player, player.getServer(), packet -> PacketDistributor.sendToPlayer(player, packet)));
    }

    static void receive(Player player, Connection connection, Consumer<ModelFrame> reply, ModelFrame packet) {
        if (player instanceof ServerPlayer serverPlayer) server(serverPlayer).accept(packet);
        else ModelTransferClient.receive(connection, packet);
    }

    @SubscribeEvent public static void tick(ServerTickEvent.Post event) {
        SERVER.values().forEach(Peer::tick);
    }
    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            Peer peer = SERVER.remove(player.connection.getConnection());
            if (peer != null) peer.close();
        }
    }
    @SubscribeEvent public static void stop(ServerStoppedEvent event) {
        SERVER.values().forEach(Peer::close);
        SERVER.clear();
    }

    // Accessed on the main thread of exactly one side. Codec work uses the background executor.
    static final class Peer {
        private final ServerPlayer player; // null at client
        private final Executor main;
        private final Consumer<ModelFrame> transport;
        final Map<UUID, Job> jobs = new HashMap<>();
        private final Map<UUID, Long> completed = new HashMap<>();

        Peer(ServerPlayer player, Executor main, Consumer<ModelFrame> transport) {
            this.player = player;
            this.main = main;
            this.transport = transport;
        }
        void send(BlockPos pos, String name, Skin skin) {
            if (jobs.size() >= MAX_SESSIONS) {
                if (player == null) ModelTransferClient.notice("已有模型传输，请稍后重试");
                else transport.accept(new ModelFrame(ModelFrame.Kind.REJECT, UUID.randomUUID(), 0, pos, name, ModelFrame.EMPTY));
                return;
            }
            Job job = new Job(UUID.randomUUID(), pos, name, true);
            jobs.put(job.id, job);
            CompletableFuture.supplyAsync(() -> {
                try {
                    byte[] bytes = ModelBytes.encode(skin, limit());
                    return new Encoded(bytes, ModelBytes.digest(bytes));
                } catch (IOException e) { throw new java.util.concurrent.CompletionException(e); }
            }, Util.backgroundExecutor()).whenCompleteAsync((encoded, error) -> {
                if (jobs.get(job.id) != job) return;
                if (error != null || encoded.bytes.length > freeBytes()) {
                    if (player != null) transport.accept(new ModelFrame(ModelFrame.Kind.REJECT, job.id, 0, pos, name, ModelFrame.EMPTY));
                    end(job, error == null ? "模型传输缓存已满" : message(error));
                    return;
                }
                job.bytes = encoded.bytes;
                job.digest = encoded.digest;
                job.total = job.bytes.length;
                open(job);
            }, main);
        }

        private int freeBytes() {
            long allocated = jobs.values().stream().mapToLong(job -> job.total).sum();
            return (int) Math.max(0, Math.min(Integer.MAX_VALUE, 2L * limit() - allocated));
        }

        void accept(ModelFrame frame) {
            Job job = jobs.get(frame.id());
            switch (frame.kind()) {
                case REJECT -> {
                    if (player == null && SkinLoader.getInstance().isWaitingFor(frame.name())) {
                        SkinLoader.getInstance().addSkin(frame.name(), null, new java.util.concurrent.TimeoutException("服务端暂时无法发送模型"));
                        ModelTransferClient.notice("服务端暂时无法发送模型");
                    }
                }
                case OPEN -> {
                    if (completed.containsKey(frame.id())) {
                        transport.accept(ModelFrame.signal(ModelFrame.Kind.DONE, frame.id(), frame.offset(), ""));
                    } else if (job == null) {
                        openIncoming(frame);
                    } else if (!job.sending && !job.decoding) {
                        transport.accept(ModelFrame.signal(ModelFrame.Kind.ACK, job.id, job.progress, ""));
                    }
                }
                case DATA -> {
                    if (job == null) {
                        if (completed.containsKey(frame.id())) transport.accept(ModelFrame.signal(ModelFrame.Kind.DONE, frame.id(), 0, ""));
                        return;
                    }
                    if (job.sending || job.decoding) return;
                    if (!job.in.append(frame.offset(), frame.data())) {
                        transport.accept(ModelFrame.signal(ModelFrame.Kind.ACK, job.id, job.progress, ""));
                        return;
                    }
                    job.progress = job.in.received;
                    job.activity = System.nanoTime();
                    if (job.progress == job.total) {
                        job.decoding = true;
                        transport.accept(ModelFrame.signal(ModelFrame.Kind.ACK, job.id, job.total, ""));
                        finish(job);
                    } else if (job.progress % ModelFrame.WINDOW == 0) {
                        transport.accept(ModelFrame.signal(ModelFrame.Kind.ACK, job.id, job.progress, ""));
                    }
                }
                case ACK -> {
                    if (job == null || !job.sending || job.bytes == null || frame.offset() < job.progress ||
                        frame.offset() > job.sent || frame.offset() != job.total && frame.offset() % ModelFrame.CHUNK != 0) return;
                    boolean first = !job.accepted;
                    job.accepted = true;
                    if (frame.offset() == job.progress && !first) return;
                    job.progress = frame.offset();
                    job.activity = System.nanoTime();
                    window(job);
                }
                case DONE -> {
                    if (job != null && job.sending && job.sent == job.total && job.accepted) end(job, null);
                }
                case FAIL, CANCEL -> {
                    if (job != null) end(job, frame.kind() == ModelFrame.Kind.FAIL ? frame.name() : "传输已取消");
                }
            }
        }

        private void openIncoming(ModelFrame frame) {
            boolean valid = frame.offset() > 0 && frame.offset() <= limit() && frame.offset() <= freeBytes() &&
                frame.data().length == 32 && jobs.size() < MAX_SESSIONS;
            if (valid) {
                valid = player == null ? SkinLoader.getInstance().isWaitingFor(frame.name()) :
                    AdvancedImportPacket.canReceive(player, frame.pos(), frame.name());
            }
            if (!valid) {
                transport.accept(ModelFrame.signal(ModelFrame.Kind.FAIL, frame.id(), 0, "接收容量、权限或目标无效"));
                if (player == null && SkinLoader.getInstance().isWaitingFor(frame.name()))
                    SkinLoader.getInstance().addSkin(frame.name(), null, new java.util.concurrent.TimeoutException("模型暂时无法接收"));
                return;
            }
            if (player != null && serverIncomingBytes + frame.offset() > 4L * limit()) {
                transport.accept(ModelFrame.signal(ModelFrame.Kind.FAIL, frame.id(), 0, "服务器正在接收其他模型"));
                return;
            }
            Job job = new Job(frame.id(), frame.pos(), frame.name(), false);
            job.total = frame.offset();
            job.in = new ModelBytes.Receiver(job.total);
            job.digest = frame.data();
            if (player != null) {
                serverIncomingBytes += job.total;
                job.target = player.level().getBlockEntity(job.pos);
                job.menu = player.containerMenu;
            }
            jobs.put(job.id, job);
            transport.accept(ModelFrame.signal(ModelFrame.Kind.ACK, job.id, 0, ""));
        }

        private void finish(Job job) {
            CompletableFuture.supplyAsync(() -> {
                try { return ModelBytes.decode(job.in.bytes, job.digest); }
                catch (IOException error) { throw new java.util.concurrent.CompletionException(error); }
            }, Util.backgroundExecutor()).whenCompleteAsync((skin, error) -> {
                if (jobs.get(job.id) != job) return;
                try {
                    if (error != null) throw new IOException(message(error));
                    if (player == null) SkinLoader.getInstance().addSkin(job.name, skin, null);
                    else {
                        if (!sameTarget(job)) throw new IOException("导入目标已变更");
                        AdvancedImportPacket.commit(player, job.pos, job.name, skin);
                    }
                    completed.put(job.id, System.nanoTime());
                    transport.accept(ModelFrame.signal(ModelFrame.Kind.DONE, job.id, job.total, ""));
                    end(job, null);
                } catch (Exception failure) {
                    transport.accept(ModelFrame.signal(ModelFrame.Kind.FAIL, job.id, job.progress, message(failure)));
                    end(job, message(failure));
                }
            }, main);
        }

        void tick() {
            long now = System.nanoTime();
            completed.entrySet().removeIf(entry -> now - entry.getValue() > TIMEOUT);
            for (Job job : new ArrayList<>(jobs.values())) {
                if (now - job.activity > TIMEOUT) cancel(job, "模型传输超时");
                else if (player != null && !job.sending && !sameTarget(job))
                    cancel(job, "建造台已关闭或目标已变更");
                else if (job.sending && job.bytes != null && now - job.lastSend > RETRY) {
                    if (!job.accepted || job.progress == job.total) open(job);
                    else { job.sent = job.progress; window(job); }
                }
            }
        }

        private boolean sameTarget(Job job) {
            return player.containerMenu == job.menu && player.level().getBlockEntity(job.pos) == job.target;
        }

        private void open(Job job) {
            job.lastSend = System.nanoTime();
            transport.accept(new ModelFrame(ModelFrame.Kind.OPEN, job.id, job.total, job.pos, job.name, job.digest));
        }
        private void window(Job job) {
            job.lastSend = System.nanoTime();
            int until = (int) Math.min(job.total, (long) job.progress + ModelFrame.WINDOW);
            while (job.sent < until) {
                int next = Math.min(until, job.sent + ModelFrame.CHUNK);
                byte[] part = Arrays.copyOfRange(job.bytes, job.sent, next);
                transport.accept(new ModelFrame(ModelFrame.Kind.DATA, job.id, job.sent, BlockPos.ZERO, "", part));
                job.sent = next;
            }
        }
        void cancel(Job job, String reason) {
            transport.accept(ModelFrame.signal(ModelFrame.Kind.CANCEL, job.id, job.progress, ""));
            end(job, reason);
        }
        void close() {
            for (var job : new ArrayList<>(jobs.values())) end(job, "连接已关闭");
            completed.clear();
        }
        private void end(Job job, String error) {
            jobs.remove(job.id);
            if (player != null && !job.sending) serverIncomingBytes -= job.total;
            if (player == null) {
                if (!job.sending) ModelTransferClient.completed(job.name);
                if (error != null && !job.sending) SkinLoader.getInstance().addSkin(job.name, null, new java.util.concurrent.CancellationException(error));
                ModelTransferClient.notice(error == null ? (job.sending ? "模型已导入" : "模型下载完成") : error);
            } else if (error != null) ModLog.debug("Model transfer {} ended: {}", job.id, error);
        }
    }

    private record Encoded(byte[] bytes, byte[] digest) {}
    static final class Job {
        final UUID id;
        final BlockPos pos;
        final String name;
        final boolean sending;
        byte[] bytes, digest;
        ModelBytes.Receiver in;
        net.minecraft.world.level.block.entity.BlockEntity target;
        net.minecraft.world.inventory.AbstractContainerMenu menu;
        int sent, progress, total;
        boolean decoding, accepted;
        long activity = System.nanoTime(), lastSend = activity;
        Job(UUID id, BlockPos pos, String name, boolean sending) {
            this.id = id; this.pos = pos; this.name = name; this.sending = sending;
        }
    }
}
