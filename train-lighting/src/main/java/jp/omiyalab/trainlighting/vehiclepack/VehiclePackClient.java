package jp.omiyalab.trainlighting.vehiclepack;

import com.mojang.brigadier.arguments.StringArgumentType;
import net.minecraft.client.Minecraft;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterClientCommandsEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.registration.NetworkRegistry;

import java.io.IOException;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Consumer;

import static jp.omiyalab.trainlighting.vehiclepack.PackMessage.Op;
import static jp.omiyalab.trainlighting.vehiclepack.PackTransfer.LOG;

@EventBusSubscriber(modid = "omiya_train_lighting", value = Dist.CLIENT)
public final class VehiclePackClient {
    private static final PackStore STORE = new PackStore(FMLPaths.GAMEDIR.get().resolve("omiya_vehicle_cache"));
    private static final Map<String, PackMessage> catalog = new LinkedHashMap<>();
    private static final Set<String> tracked = new HashSet<>();
    private static final Set<String> ready = new HashSet<>();
    private static final Set<String> install = new HashSet<>();
    private static final SequencedSet<String> queue = new LinkedHashSet<>();
    private static PackTransfer upload;
    private static PackTransfer download;
    private static Consumer<String> status;

    public static boolean ready(String sha256) { return ready.contains(sha256); }

    public static void publish(Path root, Consumer<String> progress) {
        var mc = Minecraft.getInstance();
        var connection = mc.getConnection();
        if (connection == null || !NetworkRegistry.hasChannel(connection, PackMessage.TYPE.id())) {
            progress.accept("已导出，服务器未启用整车发布");
            return;
        }
        if (status != null) {
            progress.accept("请等待当前整车完成发布");
            return;
        }
        status = progress;
        CompletableFuture.supplyAsync(() -> {
            try {
                return STORE.prepare(root);
            } catch (IOException e) {
                throw new CompletionException(e);
            }
        }, PackTransfer.WORKER).whenCompleteAsync((index, error) -> {
            if (connection != mc.getConnection() || progress != status) return;
            if (error != null) {
                finishUpload("发布失败 · " + reason(error));
                return;
            }
            try {
                upload = new PackTransfer(UUID.randomUUID(), index, STORE, PacketDistributor::sendToServer);
                PacketDistributor.sendToServer(PackMessage.header(Op.PUBLISH, upload.id, index, ""));
            } catch (IOException | RuntimeException e) {
                finishUpload("发布失败 · " + reason(e));
            }
        }, mc);
    }

    private static void finishUpload(String text) {
        var callback = status;
        upload = null;
        status = null;
        LOG.info("{}", text);
        if (callback != null) callback.accept(text);
    }

    public static void track(String sha256) {
        if (!PackIndex.isHash(sha256) || ready(sha256)) return;
        tracked.add(sha256);
        if (catalog.containsKey(sha256) && (download == null || !download.index.hash().equals(sha256)))
            queue.add(sha256);
    }

    static void receive(PackMessage packet) {
        try {
            switch (packet.op()) {
                case ANNOUNCE -> {
                    var index = packet.index();
                    catalog.put(index.hash(), packet);
                    LOG.info("catalog sha256={} vehicle={}", index.hash(), packet.notice());
                    if (tracked.contains(index.hash())) track(index.hash());
                }
                case PUBLISHED, REUSED -> {
                    if (upload == null || !upload.matches(packet)) return;
                    var index = packet.index();
                    catalog.put(index.hash(), packet);
                    boolean same = index.equals(upload.index);
                    track(index.hash());
                    LOG.info("{} sha256={} uploaded={} canonical={}", packet.op(), index.hash(), upload.bytes(), same);
                    String note = packet.op() == Op.PUBLISHED ? "已发布 " : "已复用首次发布 ";
                    finishUpload(note + index.prefix());
                    if (!same) chat("已保留服务器首版，输入 /omiya_vehicle get " + index.prefix() + " 加入蓝图库");
                }
                case NEED -> {
                    if (upload != null && upload.matches(packet)) upload.request(packet);
                }
                case CHUNK -> {
                    if (download != null && download.matches(packet) && download.accept(packet)) validate(download);
                }
                case ERROR -> {
                    if (upload != null && upload.matches(packet)) finishUpload("发布失败 · " + packet.notice());
                    if (download != null && download.matches(packet)) failDownload(new IOException(packet.notice()));
                }
                default -> { }
            }
        } catch (IOException | RuntimeException e) {
            if (upload != null && upload.matches(packet)) abortUpload(e);
            else if (download != null && download.matches(packet)) failDownload(e);
            else LOG.warn("无效整车索引", e);
        }
    }

    private static void begin(String hash) throws IOException {
        var index = catalog.get(hash).index();
        var tx = new PackTransfer(UUID.randomUUID(), index, STORE, PacketDistributor::sendToServer);
        download = tx;
        tx.checkCache().whenCompleteAsync((missing, error) -> {
            if (download != tx) return;
            if (error != null) {
                failDownload(error);
                return;
            }
            try {
                if (tx.start(missing)) validate(tx);
            } catch (IOException | RuntimeException e) {
                failDownload(e);
            }
        }, Minecraft.getInstance());
    }

    private static void validate(PackTransfer tx) {
        PackValidation.validate(STORE, tx.index).whenCompleteAsync((manifest, error) -> {
            if (download != tx) return;
            if (error != null) {
                failDownload(error);
                return;
            }
            var index = tx.index;
            try {
                STORE.commit(index);
                ready.add(index.hash());
                download = null;
                LOG.info("ready sha256={} downloaded={} units={}", index.hash(), tx.bytes(), manifest.units().size());
                if (install.remove(index.hash())) install(index, manifest);
            } catch (IOException e) {
                failDownload(e);
            }
        }, Minecraft.getInstance());
    }

    private static void install(PackIndex index, PackIndex.Manifest manifest) {
        var mc = Minecraft.getInstance();
        var connection = mc.getConnection();
        CompletableFuture.runAsync(() -> {
            try {
                STORE.install(FMLPaths.GAMEDIR.get().resolve("Sable-Schematics"), index, manifest);
            } catch (IOException e) {
                throw new CompletionException(e);
            }
        }, PackTransfer.WORKER).whenCompleteAsync((unused, error) -> {
            if (connection == mc.getConnection())
                chat(error == null ? "已加入 Sable 蓝图库 " + manifest.label() + " · " + manifest.units().size()
                        + " 张 · " + index.prefix() : "蓝图库写入失败 · " + reason(error));
        }, mc);
    }

    private static void abortUpload(Exception e) {
        var tx = upload;
        finishUpload("发布失败 · " + reason(e));
        if (Minecraft.getInstance().getConnection() != null)
            PacketDistributor.sendToServer(PackMessage.error(tx.id, tx.index.hash(), "上传中断"));
    }

    private static void failDownload(Throwable error) {
        var tx = download;
        download = null;
        if (tx == null) return;
        tx.close();
        install.remove(tx.index.hash());
        tracked.remove(tx.index.hash());
        LOG.warn("整车下载失败 sha256={}", tx.index.hash(), error);
        chat("整车同步失败 · " + reason(error) + " · /omiya_vehicle get " + tx.index.prefix() + " 重试并加入蓝图库");
    }

    private static String reason(Throwable error) {
        if (error instanceof CompletionException && error.getCause() != null) error = error.getCause();
        return Objects.toString(error.getMessage(), "资源读取失败");
    }

    private static void chat(String text) {
        var player = Minecraft.getInstance().player;
        if (player != null) player.displayClientMessage(Component.literal(text), false);
    }

    @SubscribeEvent
    public static void commands(RegisterClientCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("omiya_vehicle")
                .then(Commands.literal("list").executes(context -> {
                    if (catalog.isEmpty()) chat("服务器暂无整车版本");
                    catalog.forEach((hash, packet) -> chat(packet.notice() + " · " + hash.substring(0, 12)
                            + (ready(hash) ? " · 已缓存" : "") + " · /omiya_vehicle get " + hash.substring(0, 12)));
                    return catalog.size();
                }))
                .then(Commands.literal("get").then(Commands.argument("hash", StringArgumentType.word())
                        .executes(context -> {
                            var prefix = StringArgumentType.getString(context, "hash");
                            var matches = catalog.keySet().stream().filter(hash -> hash.startsWith(prefix)).toList();
                            if (matches.size() != 1) {
                                chat("请输入唯一版本哈希，使用 /omiya_vehicle list 查询");
                                return 0;
                            }
                            var hash = matches.getFirst();
                            install.add(hash);
                            if (download == null || !download.index.hash().equals(hash)) queue.addFirst(hash);
                            chat("正在取得整车蓝图 " + catalog.get(hash).notice());
                            return 1;
                        }))));
    }

    @SubscribeEvent
    public static void tick(ClientTickEvent.Post event) {
        if (upload != null) {
            try {
                int before = upload.bytes();
                upload.tick();
                if (upload.bytes() / 1048576 > before / 1048576)
                    status.accept("已上传 " + upload.bytes() / 1048576 + " MiB");
            } catch (IOException | RuntimeException e) {
                abortUpload(e);
            }
        }
        try {
            if (download == null && !queue.isEmpty()) begin(queue.removeFirst());
            if (download != null) {
                download.tick();
                var player = Minecraft.getInstance().player;
                if (player != null && player.tickCount % 20 == 0)
                    player.displayClientMessage(Component.literal("整车同步 " + download.index.prefix()
                            + " · 已接收 " + download.bytes() / 1024 + " KiB"), true);
            }
        } catch (IOException | RuntimeException e) {
            failDownload(e);
        }
    }

    @SubscribeEvent
    public static void logout(ClientPlayerNetworkEvent.LoggingOut event) {
        if (download != null) download.close();
        download = null;
        upload = null;
        status = null;
        catalog.clear();
        ready.clear();
        tracked.clear();
        install.clear();
        queue.clear();
    }
}
