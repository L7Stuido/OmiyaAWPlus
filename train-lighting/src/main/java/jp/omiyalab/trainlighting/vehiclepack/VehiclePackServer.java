package jp.omiyalab.trainlighting.vehiclepack;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.registration.NetworkRegistry;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

import static jp.omiyalab.trainlighting.vehiclepack.PackMessage.Op;
import static jp.omiyalab.trainlighting.vehiclepack.PackTransfer.LOG;

@EventBusSubscriber(modid = "omiya_train_lighting")
public final class VehiclePackServer {
    private static final Map<String, PackMessage> catalog = new LinkedHashMap<>();
    private static final Map<ServerPlayer, PackTransfer> uploads = new HashMap<>();
    private static final Map<ServerPlayer, PackTransfer> downloads = new HashMap<>();
    private static PackStore store;
    private static MinecraftServer server;

    /** Read only a complete published version, in manifest order. Called on the server thread. */
    public static List<Path> blueprints(MinecraftServer owner, String sha256) {
        var entry = catalog.get(sha256);
        if (owner != server || entry == null) return List.of();
        try {
            return store.blueprints(entry.index());
        } catch (IOException e) {
            LOG.warn("无效整车索引 {}", sha256, e);
            return List.of();
        }
    }

    @SubscribeEvent
    public static void start(ServerStartedEvent event) {
        server = event.getServer();
        store = new PackStore(server.getWorldPath(LevelResource.ROOT).resolve("omiya_vehicle_packs"));
        if (!Files.isDirectory(store.published())) return;
        try (var dirs = Files.list(store.published())) {
            for (var dir : dirs.toList()) {
                if (!Files.isRegularFile(dir.resolve("index.bin"))) continue;
                try {
                    var index = store.read(dir.getFileName().toString());
                    if (!store.missing(index).isEmpty()) throw new IOException("资源缺失或损坏");
                    var manifest = PackIndex.Manifest.read(store.object(index.assets().getFirst()));
                    catalog.put(index.hash(), PackMessage.header(Op.ANNOUNCE, UUID.randomUUID(), index, manifest.label()));
                    LOG.info("restored sha256={} units={}", index.hash(), manifest.units().size());
                } catch (IOException | RuntimeException e) {
                    LOG.warn("整车版本无法恢复 {}", dir.getFileName(), e);
                }
            }
        } catch (IOException e) {
            LOG.error("整车索引目录读取失败", e);
        }
    }

    @SubscribeEvent
    public static void stop(ServerStoppedEvent event) {
        uploads.values().forEach(PackTransfer::close);
        uploads.clear();
        downloads.clear();
        catalog.clear();
        server = null;
        store = null;
    }

    @SubscribeEvent
    public static void joined(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player && enabled(player))
            catalog.values().forEach(message -> PacketDistributor.sendToPlayer(player, message));
    }

    @SubscribeEvent
    public static void left(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) disconnect(player);
    }

    private static void disconnect(ServerPlayer player) {
        var upload = uploads.remove(player);
        if (upload != null) upload.close();
        downloads.remove(player);
    }

    private static boolean enabled(ServerPlayer player) {
        return NetworkRegistry.hasChannel(player.connection, PackMessage.TYPE.id());
    }

    private static void permission(ServerPlayer player) throws IOException {
        if (!player.hasPermissions(2) || !player.getAbilities().instabuild || !player.mayBuild() || player.isSpectator())
            throw new IOException("发布需要创造模式、建造权限和权限等级 2");
    }

    static void receive(ServerPlayer player, PackMessage message) {
        if (player.getServer() != server || !PackIndex.isHash(message.hash())) return;
        try {
            switch (message.op()) {
                case PUBLISH -> publish(player, message);
                case NEED -> {
                    var header = catalog.get(message.hash());
                    if (header == null) throw new IOException("整车版本未发布");
                    if (downloads.containsKey(player)) throw new IOException("请等待当前下载窗口完成");
                    var tx = new PackTransfer(message.transfer(), header.index(), store,
                            packet -> PacketDistributor.sendToPlayer(player, packet));
                    tx.request(message);
                    downloads.put(player, tx);
                }
                case CHUNK -> {
                    var tx = uploads.get(player);
                    if (tx == null || !tx.matches(message)) return;
                    permission(player);
                    if (tx.accept(message)) validate(player, tx);
                }
                case ERROR -> {
                    var tx = uploads.get(player);
                    if (tx != null && tx.matches(message)) {
                        uploads.remove(player);
                        tx.close();
                    }
                }
                default -> { }
            }
        } catch (IOException | RuntimeException e) {
            var tx = uploads.get(player);
            if (tx != null && tx.matches(message)) fail(player, tx, e);
            else PacketDistributor.sendToPlayer(player, PackMessage.error(message.transfer(), message.hash(), detail(e)));
        }
    }

    private static void publish(ServerPlayer player, PackMessage message) throws IOException {
        permission(player);
        var index = message.index();
        if (reuse(player, message.transfer(), index.hash())) return;
        var old = uploads.get(player);
        if (old != null && old.matches(message)) return;
        if (old != null) throw new IOException("请等待当前整车发布完成");
        var tx = new PackTransfer(message.transfer(), index, store, packet -> PacketDistributor.sendToPlayer(player, packet));
        uploads.put(player, tx);
        tx.checkCache().whenCompleteAsync((missing, error) -> {
            if (uploads.get(player) != tx) return;
            if (error != null) {
                fail(player, tx, error);
                return;
            }
            try {
                if (tx.start(missing)) validate(player, tx);
            } catch (IOException | RuntimeException e) {
                fail(player, tx, e);
            }
        }, server);
    }

    private static boolean reuse(ServerPlayer player, UUID transfer, String hash) throws IOException {
        var original = catalog.get(hash);
        if (original == null) return false;
        PacketDistributor.sendToPlayer(player, PackMessage.header(Op.REUSED, transfer, original.index(), original.notice()));
        LOG.info("reused sha256={} player={}", hash, player.getUUID());
        return true;
    }

    private static void validate(ServerPlayer player, PackTransfer tx) {
        PackValidation.validate(store, tx.index).whenCompleteAsync((manifest, error) -> {
            if (uploads.get(player) != tx) return;
            if (error != null) {
                fail(player, tx, error);
                return;
            }
            try {
                permission(player);
                var index = tx.index;
                if (!reuse(player, tx.id, index.hash())) {
                    var header = PackMessage.header(Op.ANNOUNCE, UUID.randomUUID(), index, manifest.label());
                    store.commit(index);
                    catalog.put(index.hash(), header);
                    LOG.info("published sha256={} units={} uploaded={} player={}", index.hash(),
                            manifest.units().size(), tx.bytes(), player.getUUID());
                    PacketDistributor.sendToPlayer(player, PackMessage.header(Op.PUBLISHED, tx.id, index, manifest.label()));
                    for (var other : server.getPlayerList().getPlayers())
                        if (other != player && enabled(other)) PacketDistributor.sendToPlayer(other, header);
                }
                uploads.remove(player);
            } catch (IOException | RuntimeException e) {
                fail(player, tx, e);
            }
        }, server);
    }

    private static String detail(Throwable error) {
        while (error.getCause() != null && error instanceof java.util.concurrent.CompletionException)
            error = error.getCause();
        return error instanceof IOException && error.getMessage() != null ? error.getMessage() : "整车资源处理失败";
    }

    private static void fail(ServerPlayer player, PackTransfer tx, Throwable error) {
        uploads.remove(player, tx);
        downloads.remove(player, tx);
        tx.close();
        LOG.warn("整车传输失败 sha256={} player={}", tx.index.hash(), player.getUUID(), error);
        PacketDistributor.sendToPlayer(player, PackMessage.error(tx.id, tx.index.hash(), detail(error)));
    }

    @SubscribeEvent
    public static void tick(ServerTickEvent.Post event) {
        if (uploads.isEmpty() && downloads.isEmpty()) return;
        for (var active : List.of(uploads, downloads)) {
            for (var player : List.copyOf(active.keySet())) {
                var tx = active.get(player);
                if (server.getPlayerList().getPlayer(player.getUUID()) != player) {
                    disconnect(player);
                    continue;
                }
                try {
                    if (tx.tick()) downloads.remove(player, tx);
                } catch (IOException | RuntimeException e) {
                    fail(player, tx, e);
                }
            }
        }
    }
}
