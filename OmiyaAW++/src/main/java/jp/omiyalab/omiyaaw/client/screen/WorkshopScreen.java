package jp.omiyalab.omiyaaw.client.screen;

import com.mojang.blaze3d.vertex.PoseStack;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import jp.omiyalab.omiyaaw.animation.ModelPayload;
import jp.omiyalab.omiyaaw.client.render.ModelPose;
import jp.omiyalab.omiyaaw.model.BbModelDefinition;
import jp.omiyalab.omiyaaw.model.BbModelLoader;
import jp.omiyalab.omiyaaw.network.ImportDocumentPayload;
import jp.omiyalab.omiyaaw.skin.SkinDocument;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.network.PacketDistributor;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.util.tinyfd.TinyFileDialogs;

public final class WorkshopScreen extends Screen {
    private final BlockPos pos;
    private SkinDocument document;
    private EditBox ox;
    private EditBox oy;
    private EditBox oz;
    private EditBox rx;
    private EditBox ry;
    private EditBox rz;
    private EditBox sx;
    private EditBox sy;
    private EditBox sz;
    private Component status = Component.empty();
    private int statusColor = 0xFFCCCCCC;

    public WorkshopScreen(BlockPos pos, SkinDocument document) {
        super(Component.translatable("gui.omiyaaw.workshop"));
        this.pos = pos;
        this.document = document == null ? SkinDocument.EMPTY : document;
    }

    @Override
    protected void init() {
        ox = field(20, 48, document.offsetX());
        oy = field(90, 48, document.offsetY());
        oz = field(160, 48, document.offsetZ());
        rx = field(20, 84, document.rotX());
        ry = field(90, 84, document.rotY());
        rz = field(160, 84, document.rotZ());
        sx = field(20, 120, document.scaleX());
        sy = field(90, 120, document.scaleY());
        sz = field(160, 120, document.scaleZ());
        addRenderableWidget(Button.builder(Component.translatable("gui.omiyaaw.import"), button -> openImport())
            .bounds(20, height - 40, 120, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.omiyaaw.save"), button -> save())
            .bounds(150, height - 40, 80, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.omiyaaw.close"), button -> onClose())
            .bounds(240, height - 40, 80, 20).build());
    }

    private EditBox field(int x, int y, float value) {
        EditBox box = new EditBox(font, x, y, 64, 18, Component.empty());
        box.setValue(format(value));
        box.setMaxLength(12);
        addRenderableWidget(box);
        return box;
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics, mouseX, mouseY, partialTick);
        super.render(graphics, mouseX, mouseY, partialTick);
        graphics.drawString(font, title, 20, 12, 0xFFFFFF, false);
        graphics.drawString(font, document.name().isBlank()
            ? Component.translatable("gui.omiyaaw.no_model")
            : Component.literal(document.name()), 20, 28, 0xFFD0D0D0, false);
        graphics.drawString(font, Component.translatable("gui.omiyaaw.offset"), 20, 38, 0xFFAAAAAA, false);
        graphics.drawString(font, Component.translatable("gui.omiyaaw.rotation"), 20, 74, 0xFFAAAAAA, false);
        graphics.drawString(font, Component.translatable("gui.omiyaaw.scale"), 20, 110, 0xFFAAAAAA, false);
        graphics.drawString(font, status, 20, height - 56, statusColor, false);
        renderPreview(graphics);
    }

    private void renderPreview(GuiGraphics graphics) {
        if (!document.hasModel()) return;
        BbModelDefinition model = BbModelLoader.get(document.modelData());
        if (model == null) return;
        SkinDocument live = liveDocument();
        PoseStack pose = graphics.pose();
        pose.pushPose();
        pose.translate(width * 0.72F, height * 0.55F, 120.0F);
        pose.scale(48.0F, -48.0F, 48.0F);
        pose.mulPose(com.mojang.math.Axis.YP.rotationDegrees((System.currentTimeMillis() % 8000L) / 8000.0F * 360.0F));
        ModelPose.render(live, Direction.NORTH, pose, minecraft.renderBuffers().bufferSource(), 0xF000F0, 0xA0000, model);
        minecraft.renderBuffers().bufferSource().endBatch();
        pose.popPose();
    }

    private SkinDocument liveDocument() {
        return document.withTransform(parse(ox, document.offsetX()), parse(oy, document.offsetY()), parse(oz, document.offsetZ()),
            parse(rx, document.rotX()), parse(ry, document.rotY()), parse(rz, document.rotZ()),
            parse(sx, document.scaleX()), parse(sy, document.scaleY()), parse(sz, document.scaleZ()));
    }

    private void openImport() {
        String selected = openFileDialog(Component.translatable("gui.omiyaaw.import").getString(),
            "*.bbmodel", "Blockbench Generic");
        if (selected == null || selected.isBlank()) return;
        importModel(Path.of(selected));
    }

    private void importModel(Path path) {
        try {
            if (!path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".bbmodel")) {
                throw new IOException("not a .bbmodel file");
            }
            String json = Files.readString(path, StandardCharsets.UTF_8);
            byte[] compressed = ModelPayload.compress(json);
            document = liveDocument().withModel(path.getFileName().toString(), compressed);
            status = Component.translatable("gui.omiyaaw.import_ok", document.name());
            statusColor = 0xFF80D4A0;
        } catch (Exception exception) {
            String message = exception.getMessage() == null ? exception.getClass().getSimpleName() : exception.getMessage();
            status = Component.translatable("gui.omiyaaw.import_failed", message);
            statusColor = 0xFFFF8585;
        }
    }

    private void save() {
        document = liveDocument();
        if (!document.hasModel()) {
            status = Component.translatable("message.omiyaaw.empty_document");
            statusColor = 0xFFFF8585;
            return;
        }
        PacketDistributor.sendToServer(new ImportDocumentPayload(pos, document));
        onClose();
    }

    private static float parse(EditBox box, float fallback) {
        try {
            return Float.parseFloat(box.getValue().trim());
        } catch (Exception ignored) {
            return fallback;
        }
    }

    private static String format(float value) {
        if (value == (int) value) return Integer.toString((int) value);
        return String.format(Locale.ROOT, "%.3f", value);
    }

    private static String openFileDialog(String title, String pattern, String description) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            PointerBuffer filters = stack.mallocPointer(1);
            filters.put(stack.UTF8(pattern)).flip();
            return TinyFileDialogs.tinyfd_openFileDialog(title, "", filters, description, false);
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
