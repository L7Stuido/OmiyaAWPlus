package moe.plushie.armourers_workshop.omiya.transfer;

import moe.plushie.armourers_workshop.core.skin.Skin;
import moe.plushie.armourers_workshop.init.ModConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.core.BlockPos;
import net.minecraft.network.Connection;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.registration.NetworkRegistry;
import java.util.UUID;
import java.lang.ref.WeakReference;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

@EventBusSubscriber(modid = ModConstants.MOD_ID, value = Dist.CLIENT)
public final class ModelTransferClient {
    private static Connection connection;
    private static ModelTransfers.Peer peer;
    private static String message = "";
    private static long messageEnd;
    private static final ConcurrentHashMap<String, Long> downloads = new ConcurrentHashMap<>();
    private static WeakReference<Runnable> sidebarLayout = new WeakReference<>(null);
    private static int sidebarHeight;
    private ModelTransferClient() {}

    public static boolean supported() {
        var listener = Minecraft.getInstance().getConnection();
        return listener != null && NetworkRegistry.hasChannel(listener, ModelFrame.TYPE.id());
    }

    public static boolean upload(BlockPos pos, String target, Skin skin) {
        if (!supported()) return false;
        var mc = Minecraft.getInstance();
        var current = mc.getConnection().getConnection();
        mc.execute(() -> {
            if (mc.getConnection() != null && mc.getConnection().getConnection() == current) {
                use(current).send(pos, target, skin);
            }
        });
        return true;
    }

    private static ModelTransfers.Peer use(Connection current) {
        if (connection != current) {
            if (peer != null) peer.close();
            downloads.clear();
            peer = new ModelTransfers.Peer(null, Minecraft.getInstance(), frame -> PacketDistributor.sendToServer(frame));
            connection = current;
        }
        return peer;
    }

    static void receive(Connection current, ModelFrame frame) {
        var mc = Minecraft.getInstance();
        if (mc.getConnection() == null || mc.getConnection().getConnection() != current) return;
        var endpoint = use(current);
        endpoint.accept(frame);
        var job = endpoint.jobs.get(frame.id());
        if (job != null && !job.sending) downloads.put(job.name, System.nanoTime());
    }

    public static boolean isDownloading(String identifier) {
        Long last = downloads.get(identifier);
        return last != null && System.nanoTime() - last < ModelTransfers.TIMEOUT;
    }

    static void notice(String value) {
        message = value;
        messageEnd = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
    }
    static void completed(String name) { downloads.remove(name); }

    public record Row(UUID id, String caption, int percent) {}
    public static List<Row> rows() {
        if (peer == null) return List.of();
        return peer.jobs.values().stream().map(job -> {
            String stage = job.total == 0 ? "准备模型" : job.decoding || job.progress == job.total ?
                "校验与入库" : job.sending ? "上传模型" : "下载模型";
            return new Row(job.id, stage, job.total == 0 ? 0 : (int) (100L * job.progress / job.total));
        }).toList();
    }
    public static String statusMessage() {
        return System.nanoTime() < messageEnd ? message : "";
    }
    public static int rowHeight() {
        return (peer == null ? 0 : peer.jobs.size() * 22) + (statusMessage().isEmpty() ? 0 : 16);
    }
    public static void attachSidebar(Runnable layout) {
        sidebarLayout = new WeakReference<>(layout);
        sidebarHeight = rowHeight();
        layout.run();
    }
    public static void detachSidebar(Runnable layout) {
        if (sidebarLayout.get() == layout) sidebarLayout.clear();
    }
    public static void cancel(UUID id) {
        if (peer == null) return;
        var job = peer.jobs.get(id);
        if (job != null) peer.cancel(job, "传输已取消");
    }

    @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut event) {
        if (peer != null) peer.close();
        peer = null;
        connection = null;
        downloads.clear();
        message = "";
    }
    @SubscribeEvent public static void tick(ClientTickEvent.Post event) {
        if (peer != null) peer.tick();
        Runnable layout = sidebarLayout.get();
        int height = rowHeight();
        if (layout != null && height != sidebarHeight) {
            sidebarHeight = height;
            layout.run();
        }
    }

    @SubscribeEvent public static void worldOverlay(RenderGuiEvent.Post event) {
        if (Minecraft.getInstance().screen == null) render(event.getGuiGraphics());
    }

    @SubscribeEvent public static void menuOverlay(ScreenEvent.Render.Post event) {
        if (isBuilder()) return;
        render(event.getGuiGraphics());
    }

    private static int width(int screenWidth) { return Math.min(166, screenWidth - 8); }

    private static void render(GuiGraphics graphics) {
        if (peer == null) return;
        int width = width(graphics.guiWidth());
        if (width < 48) return;
        int x = (graphics.guiWidth() - width) / 2;
        int y = 2;
        var font = Minecraft.getInstance().font;
        for (var job : peer.jobs.values()) {
            String stage = job.total == 0 ? "正在准备模型" :
                job.decoding || job.progress == job.total ? "模型校验与入库" :
                job.sending ? "模型上传" : "模型下载";
            int percent = job.total == 0 ? 0 : (int) (100L * job.progress / job.total);
            graphics.fill(x, y, x + width, y + 18, 0xed222222);
            graphics.drawString(font, stage + " " + percent + "%", x + 4, y + 2, 0xffffffff);
            if (Minecraft.getInstance().screen != null) graphics.drawString(font, "取消", x + width - 23, y + 2, 0xffffd167);
            graphics.fill(x + 3, y + 13, x + width - 3, y + 16, 0xff555555);
            graphics.fill(x + 3, y + 13, x + 3 + (width - 6) * percent / 100, y + 16, 0xff67c48a);
            y += 19;
        }
        if (System.nanoTime() < messageEnd && !message.isEmpty()) {
            graphics.drawCenteredString(font, font.plainSubstrByWidth(message, width), graphics.guiWidth() / 2, y + 2, 0xffffffff);
        }
    }

    @SubscribeEvent public static void click(ScreenEvent.MouseButtonPressed.Pre event) {
        if (peer == null || event.getButton() != 0 || isBuilder()) return;
        int screenWidth = event.getScreen().width;
        int width = width(screenWidth);
        int right = (screenWidth + width) / 2;
        if (event.getMouseX() < right - 26 || event.getMouseX() > right) return;
        int y = 2;
        for (var job : peer.jobs.values()) {
            if (event.getMouseY() >= y && event.getMouseY() <= y + 11) {
                peer.cancel(job, "传输已取消");
                event.setCanceled(true);
                return;
            }
            y += 19;
        }
    }

    private static boolean isBuilder() {
        var player = Minecraft.getInstance().player;
        return player != null && player.containerMenu instanceof moe.plushie.armourers_workshop.builder.menu.AdvancedBuilderMenu
            && sidebarLayout.get() != null;
    }
}
