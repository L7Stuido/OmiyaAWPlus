package jp.omiyalab.omiyadoors.client.screen;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import jp.omiyalab.omiyadoors.client.model.BbAnimation;
import jp.omiyalab.omiyadoors.client.model.BbModelLoader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import jp.omiyalab.omiyadoors.animation.ActivationMode;
import jp.omiyalab.omiyadoors.animation.BezierCurve;
import jp.omiyalab.omiyadoors.animation.CurvePreset;
import jp.omiyalab.omiyadoors.animation.DoorDefinition;
import jp.omiyalab.omiyadoors.animation.DoorKeyframe;
import jp.omiyalab.omiyadoors.animation.DoorPart;
import jp.omiyalab.omiyadoors.animation.DoorSound;

import jp.omiyalab.omiyadoors.animation.DoorVec3;
import jp.omiyalab.omiyadoors.animation.ModelPayload;
import jp.omiyalab.omiyadoors.animation.SoundPayload;
import jp.omiyalab.omiyadoors.block.CollisionSide;
import jp.omiyalab.omiyadoors.client.sound.DoorSoundPlayer;
import jp.omiyalab.omiyadoors.client.DoorPreviewState;
import jp.omiyalab.omiyadoors.client.gizmo.DoorGizmo;
import jp.omiyalab.omiyadoors.client.render.DoorGuiPreview;
import jp.omiyalab.omiyadoors.network.DoorDefinitionUpload;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;

import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.util.tinyfd.TinyFileDialogs;

/** Client-only editor. Changes remain local until Save sends one validated payload. */
public final class DoorEditorScreen extends Screen {
    private enum Tab { GENERAL, PARTS, CURVE, SOUND, TRANSFORM }
    private enum VectorSlot { PIVOT, KEY_POS, KEY_ROT }

    private final BlockPos pos;
    private final CollisionSide initialCollisionSide;
    private CollisionSide collisionSide;
    private String modelName;
    private byte[] modelData;
    private String animationClip;
    private DoorVec3 modelOffset, modelRotation;
    private List<BbAnimation> clips = List.of();
    private int durationTicks;
    private ActivationMode activationMode;
    private boolean invertedRedstone;
    private CurvePreset curvePreset;
    private double curveX1;
    private double curveY1;
    private double curveX2;
    private double curveY2;
    private DoorSound openSound;
    private DoorSound closeSound;
    private final List<DoorPart> parts = new ArrayList<>();
    private final List<Label> labels = new ArrayList<>();

    private Tab tab = Tab.GENERAL;
    private int selectedPart;
    private int selectedKey;
    private boolean mainOnLeft = true;
    private int keysPanelX = 8;
    private int keysPanelY = 8;
    private int keysPanelWidth = 156;
    private boolean draggingKeysPanel;
    private boolean layoutSeeded;
    private boolean placingKeys;
    private final List<AbstractWidget> mainWidgets = new ArrayList<>();
    private final List<AbstractWidget> keyWidgets = new ArrayList<>();
    private final List<Label> keyLabels = new ArrayList<>();
    private double previewLinear;
    private boolean playing = true;
    private long previewEpoch;
    private int panelWidth;
    private Component status = Component.empty();
    private int statusColor = 0xFF9AD7B3;
    private PreviewSlider previewSlider;
    private DoorGizmo.Mode gizmoMode = DoorGizmo.Mode.TRANSLATE;
    private boolean editOpen = true;
    private float previewYaw = 35.0F;
    private float previewPitch = -22.0F;
    private DoorGizmo.Hit dragHit;
    private boolean orbitingPreview;
    private double lastDragX;
    private double lastDragY;
    private int previewBoxX;
    private int previewBoxY;
    private int previewBoxW;
    private int previewBoxH;
    private int panelX = 8;
    private int panelY = 8;
    private boolean draggingPanel;
    private boolean looking;

    public DoorEditorScreen(BlockPos pos, DoorDefinition initial, CollisionSide initialCollisionSide) {
        super(Component.translatable("gui.omiyadoors.title"));
        this.pos = pos.immutable();
        this.initialCollisionSide = initialCollisionSide;
        this.collisionSide = initialCollisionSide;
        DoorDefinition source = initial == null ? DoorDefinition.DEFAULT : initial;
        this.modelName = source.modelName();
        this.modelData = source.modelData();
        this.animationClip = source.animationClip();
        this.modelOffset = source.modelOffset();
        this.modelRotation = source.modelRotation();
        var loaded = BbModelLoader.get(modelData);
        if (loaded != null) clips = loaded.animations();
        this.durationTicks = source.durationTicks();
        this.activationMode = source.activationMode();
        this.invertedRedstone = source.invertedRedstone();
        this.openSound = source.openSound();
        this.closeSound = source.closeSound();
        this.parts.addAll(source.parts());
        DoorKeyframe first = this.parts.getFirst().keys().getFirst();
        this.curvePreset = first.curve().preset();
        this.curveX1 = first.curve().x1();
        this.curveY1 = first.curve().y1();
        this.curveX2 = first.curve().x2();
        this.curveY2 = first.curve().y2();
        DoorPreviewState.begin(this.pos, source);
        DoorPreviewState.collisionSide(collisionSide);
        DoorPreviewState.gizmoMode(DoorPreviewState.DoorGizmoMode.TRANSLATE);
    }

    @Override
    protected void init() {
        buildWidgets();
        previewEpoch = System.currentTimeMillis();
        updatePreview();
    }

    private void buildWidgets() {
        clearWidgets();
        labels.clear();
        keyLabels.clear();
        mainWidgets.clear();
        keyWidgets.clear();
        panelWidth = 220;
        keysPanelWidth = 156;
        selectedPart = Math.max(0, Math.min(parts.size() - 1, selectedPart));
        selectedKey = Math.max(0, Math.min(currentPart().keys().size() - 1, selectedKey));
        if (!layoutSeeded) seedLayout();
        loadCurveFromKey();

        int tabY = panelY + 16;
        int tabW = 42;
        addMain(Button.builder(Component.translatable("gui.omiyadoors.tab.general"), b -> switchTab(Tab.GENERAL))
            .bounds(panelX + 6, tabY, tabW, 14).build());
        addMain(Button.builder(Component.translatable("gui.omiyadoors.tab.parts"), b -> switchTab(Tab.PARTS))
            .bounds(panelX + 6 + tabW + 2, tabY, tabW, 14).build());
        addMain(Button.builder(Component.translatable("gui.omiyadoors.tab.curve"), b -> switchTab(Tab.CURVE))
            .bounds(panelX + 6 + (tabW + 2) * 2, tabY, tabW, 14).build());
        addMain(Button.builder(Component.translatable("gui.omiyadoors.tab.sound"), b -> switchTab(Tab.SOUND))
            .bounds(panelX + 6 + (tabW + 2) * 3, tabY, tabW, 14).build());
        addMain(Button.builder(Component.literal("⇄"), b -> {
            mainOnLeft = !mainOnLeft;
            layoutSeeded = false;
            buildWidgets();
        }).bounds(panelX + panelWidth - 28, tabY, 16, 14).build());

        switch (tab) {
            case GENERAL -> buildGeneralTab();
            case PARTS -> buildPartsTab();
            case CURVE -> buildCurveTab();
            case SOUND -> buildSoundTab();
            case TRANSFORM -> buildTransformTab();
        }

        buildKeysPanel();

        int bottom = panelY + overlayBottom() - 22;
        previewSlider = addMain(new PreviewSlider(panelX + 6, bottom - 16, 100, 14, previewLinear));
        addMain(Button.builder(playLabel(), b -> {
            playing = !playing;
            previewEpoch = System.currentTimeMillis() - (long) (previewLinear * durationTicks * 50.0D);
            b.setMessage(playLabel());
        }).bounds(panelX + 110, bottom - 16, 36, 14).build());
        addMain(Button.builder(Component.translatable("gui.omiyadoors.preview_closed"), b -> {
            playing = false;
            previewLinear = 0.0D;
            if (previewSlider != null) previewSlider.setProgress(0.0D);
            updatePreview();
        }).bounds(panelX + 6, bottom, 52, 14).build());
        addMain(Button.builder(Component.translatable("gui.omiyadoors.preview_open"), b -> {
            playing = false;
            previewLinear = 1.0D;
            if (previewSlider != null) previewSlider.setProgress(1.0D);
            updatePreview();
        }).bounds(panelX + 62, bottom, 52, 14).build());
        addMain(Button.builder(Component.translatable("gui.omiyadoors.save"), b -> save())
            .bounds(panelX + 118, bottom, 44, 14).build());
        addMain(Button.builder(Component.translatable("gui.omiyadoors.cancel"), b -> onClose())
            .bounds(panelX + 166, bottom, 44, 14).build());
        setFocused(null);
    }

    private void seedLayout() {
        panelY = 8;
        keysPanelY = 8;
        if (mainOnLeft) {
            panelX = 8;
            keysPanelX = Math.max(8, this.width - keysPanelWidth);
        } else {
            keysPanelX = 8;
            panelX = Math.max(8, this.width - panelWidth);
        }
        layoutSeeded = true;
    }

    private <T extends AbstractWidget> T addMain(T widget) {
        mainWidgets.add(widget);
        return addRenderableWidget(widget);
    }

    private <T extends AbstractWidget> T addKey(T widget) {
        keyWidgets.add(widget);
        return addRenderableWidget(widget);
    }

    private int px(int x) { return panelX + x - 2; }
    private int py(int y) { return panelY + y - 2; }

    private void buildGeneralTab() {
        label(px(8), py(38), "gui.omiyadoors.model");
        addMain(Button.builder(Component.translatable("gui.omiyadoors.import"), b -> openImportDialog())
            .bounds(px(8), py(50), 204, 14).build());
        labels.add(new Label(px(8), py(68), Component.literal(trim(modelName, 28)), 0xFFB8C1CC));

        label(px(8), py(84), "gui.omiyadoors.duration");
        textField(px(110), py(80), 102, Integer.toString(durationTicks), value -> {
            Integer parsed = parseInt(value);
            if (parsed != null) {
                durationTicks = Math.max(DoorDefinition.MIN_DURATION, Math.min(DoorDefinition.MAX_DURATION, parsed));
                updatePreview();
            }
        }).setMaxLength(5);

        addMain(Button.builder(activationLabel(), b -> {
            ActivationMode[] values = ActivationMode.values();
            activationMode = values[(activationMode.ordinal() + 1) % values.length];
            b.setMessage(activationLabel());
            updatePreview();
        }).bounds(px(8), py(100), 204, 14).build());
        addMain(Button.builder(Component.translatable("gui.omiyadoors.invert_redstone")
            .append(": ").append(booleanLabel(invertedRedstone)), b -> {
            invertedRedstone = !invertedRedstone;
            b.setMessage(Component.translatable("gui.omiyadoors.invert_redstone")
                .append(": ").append(booleanLabel(invertedRedstone)));
            updatePreview();
        }).bounds(px(8), py(118), 204, 14).build());

        addMain(Button.builder(collisionSideLabel(), b -> {
            collisionSide = collisionSide.next();
            b.setMessage(collisionSideLabel());
            updatePreview();
        }).bounds(px(8), py(138), 204, 14)
            .tooltip(net.minecraft.client.gui.components.Tooltip.create(
                Component.translatable("gui.omiyadoors.collision_side.hint"))).build());

        addMain(Button.builder(Component.translatable("gui.omiyadoors.preset.slide"), b -> applyMotionPreset(0))
            .bounds(px(8), py(158), 64, 14).build());
        addMain(Button.builder(Component.translatable("gui.omiyadoors.preset.rotate"), b -> applyMotionPreset(1))
            .bounds(px(76), py(158), 64, 14).build());
        addMain(Button.builder(Component.translatable("gui.omiyadoors.preset.multihinge"), b -> applyMotionPreset(2))
            .bounds(px(144), py(158), 68, 14).build());
        if (!clips.isEmpty()) {
            var selected = clips.stream().filter(c -> c.id().equals(animationClip)).findFirst().orElse(null);
            addMain(Button.builder(Component.translatable("gui.omiyadoors.bb_animation").append(" ")
                .append(selected == null ? Component.translatable("gui.omiyadoors.bb_manual") : Component.literal(trim(selected.name(),24))), b -> {
                int index = selected == null ? 0 : clips.indexOf(selected) + 1;
                while (index < clips.size() && !clips.get(index).unsupported().isEmpty()) index++;
                if (index == clips.size()) {
                    animationClip = "";
                    if (selected == null) {
                        status = Component.translatable("gui.omiyadoors.import_failed", clips.getFirst().unsupported());
                        statusColor = 0xFFFF8585;
                    }
                } else {
                    var clip = clips.get(index);
                    selectClip(clip);
                }
                updatePreview();
                buildWidgets();
            }).bounds(px(8),py(176),99,14).build());
            addMain(Button.builder(Component.translatable("gui.omiyadoors.transform"), b -> switchTab(Tab.TRANSFORM))
                .bounds(px(110),py(176),102,14).build());
        }
    }

    private void buildTransformTab() {
        label(px(8), py(40), "gui.omiyadoors.transform");
        String[] axes = {"X","Y","Z"};
        for (int i=0;i<axes.length;i++)
            labels.add(new Label(px(85+i*46),py(56),Component.literal(axes[i]),0xFFD7DCE2));
        modelVectorRow(70, true);
        modelVectorRow(92, false);
        addMain(Button.builder(Component.translatable("gui.omiyadoors.transform.reset"), button -> {
            modelOffset = DoorVec3.ZERO;
            modelRotation = DoorVec3.ZERO;
            updatePreview();
            buildWidgets();
        }).bounds(px(8),py(114),204,14).build());
    }

    private void modelVectorRow(int y, boolean position) {
        String key = position ? "gui.omiyadoors.transform.offset" : "gui.omiyadoors.transform.rotation";
        label(px(8),py(y+3),key);
        DoorVec3 vector = position ? modelOffset : modelRotation;
        float[] values = {vector.x(),vector.y(),vector.z()};
        for (int axis=0;axis<3;axis++) {
            int component = axis;
            EditBox box = textField(px(76+axis*46),py(y),44,format(values[axis]),value -> {
                Double number = parseDouble(value);
                if (number == null || !Double.isFinite(number)) return;
                float v=number.floatValue();
                DoorVec3 current=position ? modelOffset : modelRotation;
                DoorVec3 next=new DoorVec3(component==0 ? v : current.x(),component==1 ? v : current.y(),component==2 ? v : current.z());
                if (position) modelOffset=next; else modelRotation=next;
                updatePreview();
            });
            box.setMaxLength(12);
            box.setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.translatable(key)
                .append(" " + "XYZ".charAt(axis))));
        }
    }

    private Component collisionSideLabel() {
        return Component.translatable("gui.omiyadoors.collision_side",
            Component.translatable("gui.omiyadoors.collision_side." + collisionSide.getSerializedName()));
    }

    private void buildPartsTab() {
        selectedPart = Math.max(0, Math.min(parts.size() - 1, selectedPart));
        DoorPreviewState.selectPart(selectedPart);
        DoorPart part = parts.get(selectedPart);
        int right = panelWidth - 18;

        addMain(Button.builder(Component.literal("<"), b -> selectPart(-1)).bounds(px(8), py(38), 16, 14).build());
        addMain(Button.builder(Component.literal((selectedPart + 1) + "/" + parts.size()), b -> {})
            .bounds(px(26), py(38), 52, 14).build());
        addMain(Button.builder(Component.literal(">"), b -> selectPart(1)).bounds(px(80), py(38), 16, 14).build());
        addMain(Button.builder(Component.literal("+"), b -> addPart()).bounds(px(100), py(38), 16, 14).build());
        Button remove = Button.builder(Component.literal("-"), b -> removePart()).bounds(px(118), py(38), 16, 14).build();
        remove.active = parts.size() > 1;
        addMain(remove);

        textField(px(8), py(56), 204, part.name(), value -> replacePart(currentPart().withName(value))).setMaxLength(64);
        textField(px(8), py(72), 204, part.modelGroup(), value -> replacePart(currentPart().withGroup(value))).setMaxLength(64);
        addMain(Button.builder(parentLabel(part.parent()), b -> {
            int next = partParentNext(currentPart().parent());
            replacePart(currentPart().withParent(next));
            b.setMessage(parentLabel(next));
        }).bounds(px(8), py(88), 204, 14).build());
        addMain(Button.builder(gizmoLabel(), b -> {
            gizmoMode = switch (gizmoMode) {
                case TRANSLATE -> DoorGizmo.Mode.ROTATE;
                case ROTATE -> DoorGizmo.Mode.PIVOT;
                case PIVOT -> DoorGizmo.Mode.TRANSLATE;
            };
            DoorPreviewState.gizmoMode(switch (gizmoMode) {
                case TRANSLATE -> DoorPreviewState.DoorGizmoMode.TRANSLATE;
                case ROTATE -> DoorPreviewState.DoorGizmoMode.ROTATE;
                case PIVOT -> DoorPreviewState.DoorGizmoMode.PIVOT;
            });
            b.setMessage(gizmoLabel());
        }).bounds(px(8), py(106), 204, 14).build());
        addMain(Button.builder(Component.translatable("gui.omiyadoors.import_part_model"),
            b -> importPartModel()).bounds(px(8), py(122), 140, 14).build());
        addMain(Button.builder(Component.translatable("gui.omiyadoors.clear_part_model"), b -> {
            replacePart(currentPart().withAttached("", new byte[0]));
            buildWidgets();
        }).bounds(px(152), py(122), 60, 14).build());
        labels.add(new Label(px(8), py(140), Component.literal(part.hasAttachedModel()
            ? trim(part.attachedModelName(), 28)
            : Component.translatable("gui.omiyadoors.part_uses_group").getString()), 0xFFB8C1CC));

        compactVector(py(156), "P", VectorSlot.PIVOT, part.pivot());
        labels.add(new Label(px(8), py(174), Component.translatable("gui.omiyadoors.keyframes.hint"), 0xFFB8C1CC));
    }

    private int kx(int x) { return keysPanelX + x - 2; }
    private int ky(int y) { return keysPanelY + y - 2; }
    private int keysInner() { return keysPanelWidth - 16; }

    private void buildKeysPanel() {
        placingKeys = true;
        DoorPart part = currentPart();
        selectedKey = Math.max(0, Math.min(part.keys().size() - 1, selectedKey));
        DoorPreviewState.selectKey(selectedKey);
        DoorKeyframe key = part.key(selectedKey);
        int inner = keysInner();
        keyLabels.add(new Label(kx(8), ky(4), Component.translatable("gui.omiyadoors.keyframes"), 0xFFE8F4F4));
        addKey(Button.builder(Component.literal("<"), b -> selectKey(-1)).bounds(kx(6), ky(20), 14, 14).build());
        addKey(Button.builder(Component.literal((selectedKey + 1) + "/" + part.keys().size()), b -> jumpToKey())
            .bounds(kx(22), ky(20), 40, 14).build());
        addKey(Button.builder(Component.literal(">"), b -> selectKey(1)).bounds(kx(64), ky(20), 14, 14).build());
        Button add = Button.builder(Component.literal("+"), b -> addKey()).bounds(kx(80), ky(20), 14, 14).build();
        add.active = part.keys().size() < DoorKeyframe.MAX_PER_PART;
        addKey(add);
        Button remove = Button.builder(Component.literal("-"), b -> removeKey()).bounds(kx(96), ky(20), 14, 14).build();
        remove.active = selectedKey > 0 && selectedKey < part.keys().size() - 1;
        addKey(remove);
        addKey(Button.builder(Component.translatable("gui.omiyadoors.key.jump"), b -> jumpToKey())
            .bounds(kx(112), ky(20), inner - 106, 14).build());

        keyLabels.add(new Label(kx(6), ky(40), Component.translatable("gui.omiyadoors.key.at"), 0xFFD7DCE2));
        EditBox atBox = textField(kx(52), ky(36), inner - 46, format(key.at() * 100.0D), value -> {
            Double parsed = parseDouble(value);
            if (parsed != null && selectedKey > 0 && selectedKey < currentPart().keys().size() - 1) {
                replacePart(currentPart().withKey(selectedKey, currentKey().withAt((float) (parsed / 100.0D))));
            }
        });
        atBox.setMaxLength(6);
        atBox.setEditable(selectedKey > 0 && selectedKey < part.keys().size() - 1);

        compactKeyVector(ky(54), "XYZ", VectorSlot.KEY_POS, key.position());
        compactKeyVector(ky(70), "ROT", VectorSlot.KEY_ROT, key.rotation());

        if (selectedKey < part.keys().size() - 1) {
            keyLabels.add(new Label(kx(6), ky(88), Component.translatable("gui.omiyadoors.key.curve"), 0xFFD7DCE2));
            addKey(Button.builder(curveLabel(), b -> {
                CurvePreset[] values = CurvePreset.values();
                curvePreset = values[(curvePreset.ordinal() + 1) % values.length];
                applyPresetValues();
                writeCurveToKey();
                b.setMessage(curveLabel());
                buildWidgets();
            }).bounds(kx(6), ky(100), inner, 14).build());
        } else {
            keyLabels.add(new Label(kx(6), ky(88), Component.translatable("gui.omiyadoors.key.last"), 0xFFB8C1CC));
        }

        keyLabels.add(new Label(kx(6), ky(118), Component.translatable("gui.omiyadoors.key.sound"), 0xFFE6E9ED));
        String soundName = key.sound().isSilent()
            ? Component.translatable("gui.omiyadoors.sound.none").getString()
            : (key.sound().isCustom() ? trim(key.sound().name(), 16)
                : Component.translatable("gui.omiyadoors.sound.vanilla").getString());
        keyLabels.add(new Label(kx(6), ky(130), Component.literal(soundName), 0xFFB8C1CC));
        int bw = Math.max(32, (inner - 6) / 4);
        addKey(Button.builder(Component.translatable("gui.omiyadoors.import_ogg"), b -> importKeySound())
            .bounds(kx(6), ky(144), bw, 14).build());
        addKey(Button.builder(Component.translatable("gui.omiyadoors.sound.vanilla"), b -> {
            replacePart(currentPart().withKey(selectedKey, currentKey().withSound(DoorSound.VANILLA)));
            buildWidgets();
        }).bounds(kx(6 + bw + 2), ky(144), bw, 14).build());
        addKey(Button.builder(Component.translatable("gui.omiyadoors.clear_ogg"), b -> {
            replacePart(currentPart().withKey(selectedKey, currentKey().withSound(DoorSound.SILENT)));
            buildWidgets();
        }).bounds(kx(6 + (bw + 2) * 2), ky(144), bw, 14).build());
        addKey(Button.builder(Component.translatable("gui.omiyadoors.preview_sound"), b -> {
            if (minecraft != null && minecraft.level != null) {
                DoorSoundPlayer.playCue(minecraft.level, pos, currentKey().sound());
            }
        }).bounds(kx(6 + (bw + 2) * 3), ky(144), inner - (bw + 2) * 3, 14).build());
        addKey(new KeySoundSlider(kx(6), ky(162), inner, true, key.sound().volume() / 2.0D));
        addKey(new KeySoundSlider(kx(6), ky(178), inner, false, (key.sound().pitch() - 0.5D) / 1.5D));
        placingKeys = false;
    }

    private void buildCurveTab() {
        addMain(Button.builder(curveLabel(), b -> {
            CurvePreset[] values = CurvePreset.values();
            curvePreset = values[(curvePreset.ordinal() + 1) % values.length];
            applyPresetValues();
            writeCurveToKey();
            b.setMessage(curveLabel());
            buildWidgets();
            updatePreview();
        }).bounds(px(8), py(38), 204, 14).build());
        compactCoord(py(56), "P1x", curveX1, value -> { curveX1 = value; writeCurveToKey(); });
        compactCoord(py(72), "P1y", curveY1, value -> { curveY1 = value; writeCurveToKey(); });
        compactCoord(py(88), "P2x", curveX2, value -> { curveX2 = value; writeCurveToKey(); });
        compactCoord(py(104), "P2y", curveY2, value -> { curveY2 = value; writeCurveToKey(); });
        labels.add(new Label(px(8), py(176), Component.translatable("gui.omiyadoors.key.curve_hint"), 0xFFB8C1CC));
    }

    private void compactCoord(int y, String name, double initial, Consumer<Double> setter) {
        labels.add(new Label(px(8), y + 3, Component.literal(name), 0xFFD7DCE2));
        textField(px(48), y, 164, format(initial), value -> {
            Double parsed = parseDouble(value);
            if (parsed != null) {
                setter.accept(parsed);
                curvePreset = CurvePreset.CUSTOM;
                updatePreview();
            }
        }).setMaxLength(12);
    }

    private void buildSoundTab() {
        soundRow(true, py(38));
        soundRow(false, py(118));
    }

    private void soundRow(boolean open, int y) {
        DoorSound current = open ? openSound : closeSound;
        labels.add(new Label(px(8), y, Component.translatable(open ? "gui.omiyadoors.open_sound" : "gui.omiyadoors.close_sound"), 0xFFE6E9ED));
        String name = current.isCustom() ? trim(current.name(), 22)
            : Component.translatable("gui.omiyadoors.sound.vanilla").getString();
        labels.add(new Label(px(8), y + 12, Component.literal(name), 0xFFB8C1CC));
        addMain(Button.builder(Component.translatable("gui.omiyadoors.import_ogg"), b -> importSound(open))
            .bounds(px(8), y + 24, 66, 14).build());
        addMain(Button.builder(Component.translatable("gui.omiyadoors.clear_ogg"), b -> {
            if (open) openSound = DoorSound.VANILLA;
            else closeSound = DoorSound.VANILLA;
            buildWidgets();
        }).bounds(px(78), y + 24, 66, 14).build());
        addMain(Button.builder(Component.translatable("gui.omiyadoors.preview_sound"), b -> {
            if (minecraft != null && minecraft.level != null) {
                DoorSoundPlayer.play(minecraft.level, pos, workingDefinition(), open);
            }
        }).bounds(px(148), y + 24, 64, 14).build());
        addMain(new SoundSlider(px(8), y + 42, 204, true, open, current.volume() / 2.0D));
        addMain(new SoundSlider(px(8), y + 58, 204, false, open, (current.pitch() - 0.5D) / 1.5D));
    }

    private void coordinateField(int labelX, int fieldX, int y, String name, double initial, Consumer<Double> setter) {
        labels.add(new Label(labelX, y + 6, Component.literal(name), 0xFFD7DCE2));
        textField(fieldX, y, 110, format(initial), value -> {
            Double parsed = parseDouble(value);
            if (parsed != null) {
                setter.accept(parsed);
                curvePreset = CurvePreset.CUSTOM;
                updatePreview();
            }
        }).setMaxLength(12);
    }

    private void compactVector(int y, String prefix, VectorSlot slot, DoorVec3 value) {
        compactVectorAt(px(8), px(28), y, prefix, slot, value);
    }

    private void compactKeyVector(int y, String prefix, VectorSlot slot, DoorVec3 value) {
        compactVectorAt(kx(6), kx(28), y, prefix, slot, value, 36);
    }

    private void compactVectorAt(int labelX, int fieldX, int y, String prefix, VectorSlot slot, DoorVec3 value) {
        compactVectorAt(labelX, fieldX, y, prefix, slot, value, 54);
    }

    private void compactVectorAt(int labelX, int fieldX, int y, String prefix, VectorSlot slot, DoorVec3 value, int fieldW) {
        (placingKeys ? keyLabels : labels).add(new Label(labelX, y + 3, Component.literal(prefix), 0xFFD7DCE2));
        float[] values = {value.x(), value.y(), value.z()};
        for (int axis = 0; axis < 3; axis++) {
            final int selectedAxis = axis;
            textField(fieldX + axis * (fieldW + 2), y, fieldW, format(values[axis]), text -> {
                Double parsed = parseDouble(text);
                if (parsed != null) setVector(slot, selectedAxis, parsed.floatValue());
            }).setMaxLength(8);
        }
    }

    private void vectorRow(int y, String key, VectorSlot slot, DoorVec3 value) {
        label(16, y + 6, key);
        int start = 176;
        int gap = 4;
        int width = Math.max(42, (panelWidth - start - 18 - gap * 2) / 3);
        float[] values = {value.x(), value.y(), value.z()};
        for (int axis = 0; axis < 3; axis++) {
            final int selectedAxis = axis;
            textField(start + axis * (width + gap), y, width, format(values[axis]), text -> {
                Double parsed = parseDouble(text);
                if (parsed != null) setVector(slot, selectedAxis, parsed.floatValue());
            }).setMaxLength(12);
        }
    }

    private EditBox textField(int x, int y, int width, String value, Consumer<String> responder) {
        EditBox box = new EditBox(this.font, x, y, Math.max(24, width), 14, Component.empty());
        box.setValue(value == null ? "" : value);
        box.setResponder(responder);
        if (placingKeys) keyWidgets.add(box);
        else mainWidgets.add(box);
        addRenderableWidget(box);
        return box;
    }

    private void switchTab(Tab value) {
        tab = value;
        buildWidgets();
    }

    private void selectPart(int delta) {
        selectedPart = Math.floorMod(selectedPart + delta, parts.size());
        selectedKey = 0;
        DoorPreviewState.selectPart(selectedPart);
        DoorPreviewState.selectKey(0);
        buildWidgets();
    }

    private void selectKey(int delta) {
        selectedKey = Math.floorMod(selectedKey + delta, currentPart().keys().size());
        DoorPreviewState.selectKey(selectedKey);
        jumpToKey();
        buildWidgets();
    }

    private void addKey() {
        DoorPart updated = currentPart().insertKeyAfter(selectedKey);
        if (updated.keys().size() == currentPart().keys().size()) return;
        replacePart(updated);
        selectedKey = Math.min(selectedKey + 1, updated.keys().size() - 1);
        DoorPreviewState.selectKey(selectedKey);
        jumpToKey();
        buildWidgets();
    }

    private void removeKey() {
        DoorPart updated = currentPart().removeKey(selectedKey);
        replacePart(updated);
        selectedKey = Math.min(selectedKey, updated.keys().size() - 1);
        DoorPreviewState.selectKey(selectedKey);
        buildWidgets();
        updatePreview();
    }

    private void jumpToKey() {
        playing = false;
        previewLinear = currentKey().at();
        if (previewSlider != null) previewSlider.setProgress(previewLinear);
        updatePreview();
    }

    private DoorKeyframe currentKey() {
        return currentPart().key(selectedKey);
    }

    private void loadCurveFromKey() {
        DoorKeyframe key = currentPart().key(selectedKey);
        BezierCurve curve = key.curve();
        curvePreset = curve.preset();
        curveX1 = curve.x1();
        curveY1 = curve.y1();
        curveX2 = curve.x2();
        curveY2 = curve.y2();
    }

    private void writeCurveToKey() {
        if (selectedKey >= currentPart().keys().size() - 1) return;
        BezierCurve curve = new BezierCurve(curvePreset, curveX1, curveY1, curveX2, curveY2);
        replacePart(currentPart().withKey(selectedKey, currentKey().withCurve(curve)));
    }

    private void addPart() {
        if (parts.size() >= DoorDefinition.MAX_PARTS) return;
        DoorPart added = new DoorPart("Part " + (parts.size() + 1), "root", -1, DoorVec3.ZERO,
            DoorVec3.ZERO, DoorVec3.ZERO, DoorVec3.ZERO, DoorVec3.ZERO);
        parts.add(added);
        selectedPart = parts.size() - 1;
        DoorPreviewState.selectPart(selectedPart);
        buildWidgets();
        updatePreview();
    }

    private void removePart() {
        if (parts.size() <= 1) return;
        int removed = selectedPart;
        parts.remove(removed);
        for (int i = 0; i < parts.size(); i++) {
            DoorPart part = parts.get(i);
            int parent = part.parent();
            if (parent == removed) parent = -1;
            else if (parent > removed) parent--;
            if (parent != part.parent()) parts.set(i, part.withParent(parent));
        }
        selectedPart = Math.min(selectedPart, parts.size() - 1);
        DoorPreviewState.selectPart(selectedPart);
        buildWidgets();
        updatePreview();
    }

    private void setVector(VectorSlot slot, int axis, float component) {
        DoorPart part = currentPart();
        DoorKeyframe key = part.key(selectedKey);
        DoorVec3 original = switch (slot) {
            case PIVOT -> part.pivot();
            case KEY_POS -> key.position();
            case KEY_ROT -> key.rotation();
        };
        DoorVec3 updated = axis == 0 ? new DoorVec3(component, original.y(), original.z())
            : axis == 1 ? new DoorVec3(original.x(), component, original.z())
            : new DoorVec3(original.x(), original.y(), component);
        replacePart(switch (slot) {
            case PIVOT -> part.withPivot(updated);
            case KEY_POS -> part.withKey(selectedKey, key.withPosition(updated));
            case KEY_ROT -> part.withKey(selectedKey, key.withRotation(updated));
        });
    }

    private void applyMotionPreset(int preset) {
        List<DoorPart> updated = new ArrayList<>();
        for (int i = 0; i < parts.size(); i++) {
            DoorPart part = parts.get(i);
            if (preset == 0) {
                updated.add(new DoorPart(part.name(), part.modelGroup(), -1, part.pivot(),
                    part.closedPosition(), new DoorVec3(16.0F, 0.0F, 0.0F), part.closedRotation(), DoorVec3.ZERO,
                    part.attachedModelName(), part.attachedModel()));
            } else if (preset == 1) {
                updated.add(new DoorPart(part.name(), part.modelGroup(), -1, part.pivot(),
                    part.closedPosition(), DoorVec3.ZERO, part.closedRotation(), new DoorVec3(0.0F, 90.0F, 0.0F),
                    part.attachedModelName(), part.attachedModel()));
            } else {
                int parent = i == 0 ? -1 : i - 1;
                float angle = i == 0 ? 90.0F : (i % 2 == 0 ? 180.0F : -180.0F);
                updated.add(new DoorPart(part.name(), part.modelGroup(), parent, part.pivot(),
                    part.closedPosition(), DoorVec3.ZERO, part.closedRotation(), new DoorVec3(0.0F, angle, 0.0F),
                    part.attachedModelName(), part.attachedModel()));
            }
        }
        parts.clear();
        parts.addAll(updated);
        selectedKey = 0;
        status = Component.translatable(preset == 0 ? "gui.omiyadoors.preset.slide"
            : preset == 1 ? "gui.omiyadoors.preset.rotate" : "gui.omiyadoors.preset.multihinge");
        statusColor = 0xFF80D4A0;
        buildWidgets();
        updatePreview();
    }

    private void replacePart(DoorPart part) {
        parts.set(selectedPart, part);
        updatePreview();
    }

    private DoorPart currentPart() {
        return parts.get(selectedPart);
    }

    private DoorDefinition workingDefinition() {
        return new DoorDefinition(modelName, modelData, durationTicks, activationMode, invertedRedstone,
            new BezierCurve(curvePreset, curveX1, curveY1, curveX2, curveY2), parts, openSound, closeSound, "", animationClip, modelOffset, modelRotation);
    }

    private void updatePreview() {
        DoorPreviewState.update(workingDefinition(), previewLinear);
        DoorPreviewState.collisionSide(collisionSide);
        DoorPreviewState.selectKey(selectedKey);
    }

    private void save() {
        DoorDefinition definition = workingDefinition();
        DoorDefinitionUpload.send(pos, definition, initialCollisionSide, collisionSide);
        onClose();
    }

    private void importKeySound() {
        String selected = openFileDialog(Component.translatable("gui.omiyadoors.import_ogg").getString(), "*.ogg", "Ogg Vorbis");
        if (selected == null || selected.isBlank()) return;
        Path path = Path.of(selected);
        try {
            if (!path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".ogg")) {
                throw new IOException("not an .ogg file");
            }
            byte[] compressed = SoundPayload.compress(Files.readAllBytes(path));
            DoorSound imported = new DoorSound(path.getFileName().toString(), compressed, 0.8F, 1.0F);
            replacePart(currentPart().withKey(selectedKey, currentKey().withSound(imported)));
            status = Component.translatable("gui.omiyadoors.import_ok", imported.name());
            statusColor = 0xFF80D4A0;
            buildWidgets();
        } catch (Exception exception) {
            String message = exception.getMessage() == null ? exception.getClass().getSimpleName() : exception.getMessage();
            status = Component.translatable("gui.omiyadoors.import_failed", message);
            statusColor = 0xFFFF8585;
        }
    }

    private void importSound(boolean open) {
        String selected = openFileDialog(Component.translatable("gui.omiyadoors.import_ogg").getString(), "*.ogg", "Ogg Vorbis");
        if (selected == null || selected.isBlank()) return;
        Path path = Path.of(selected);
        try {
            if (!path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".ogg")) {
                throw new IOException("not an .ogg file");
            }
            byte[] compressed = SoundPayload.compress(Files.readAllBytes(path));
            DoorSound imported = new DoorSound(path.getFileName().toString(), compressed, 0.8F, 1.0F);
            if (open) openSound = imported;
            else closeSound = imported;
            status = Component.translatable("gui.omiyadoors.import_ok", imported.name());
            statusColor = 0xFF80D4A0;
            buildWidgets();
        } catch (Exception exception) {
            String message = exception.getMessage() == null ? exception.getClass().getSimpleName() : exception.getMessage();
            status = Component.translatable("gui.omiyadoors.import_failed", message);
            statusColor = 0xFFFF8585;
        }
    }

    private void importPartModel() {
        String selected = openFileDialog(Component.translatable("gui.omiyadoors.import_part_model").getString(),
            "*.bbmodel", "Blockbench Generic");
        if (selected == null || selected.isBlank()) return;
        Path path = Path.of(selected);
        try {
            if (!path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".bbmodel")) {
                throw new IOException("not a .bbmodel file");
            }
            if (Files.size(path)>ModelPayload.MAX_JSON_BYTES) throw new IOException("bbmodel 超过 50 MiB");
            byte[] compressed = ModelPayload.compress(Files.readString(path, StandardCharsets.UTF_8));
            BbModelLoader.load(compressed);
            String fileName = path.getFileName().toString();
            DoorPart current = currentPart();
            boolean occupyCurrent = !current.hasAttachedModel()
                && current.modelGroup().equals("root")
                && current.name().startsWith("Part ");
            if (occupyCurrent) {
                replacePart(current.withAttached(fileName, compressed));
            } else {
                if (parts.size() >= DoorDefinition.MAX_PARTS) return;
                String group = "attached-" + (parts.size() + 1);
                DoorPart added = new DoorPart(fileName, group, selectedPart, current.pivot(),
                    DoorVec3.ZERO, DoorVec3.ZERO, DoorVec3.ZERO, DoorVec3.ZERO, fileName, compressed);
                parts.add(added);
                selectedPart = parts.size() - 1;
                DoorPreviewState.selectPart(selectedPart);
            }
            status = Component.translatable("gui.omiyadoors.import_ok", fileName);
            statusColor = 0xFF80D4A0;
            buildWidgets();
            updatePreview();
        } catch (Exception exception) {
            String message = exception.getMessage() == null ? exception.getClass().getSimpleName() : exception.getMessage();
            status = Component.translatable("gui.omiyadoors.import_failed", message);
            statusColor = 0xFFFF8585;
        }
    }

    private void openImportDialog() {
        String selected = openFileDialog(Component.translatable("gui.omiyadoors.import").getString(),
            "*.bbmodel", "Blockbench Generic");
        if (selected != null && !selected.isBlank()) importModel(Path.of(selected));
    }

    private static String openFileDialog(String title, String pattern, String description) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            PointerBuffer filters = stack.mallocPointer(1);
            filters.put(stack.UTF8(pattern)).flip();
            return TinyFileDialogs.tinyfd_openFileDialog(title, "", filters, description, false);
        }
    }

    private void importModel(Path path) {
        try {
            if (!path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".bbmodel")) {
                throw new IOException("not a .bbmodel file");
            }
            if (Files.size(path)>ModelPayload.MAX_JSON_BYTES) throw new IOException("bbmodel 超过 50 MiB");
            String json = Files.readString(path, StandardCharsets.UTF_8);
            byte[] compressed = ModelPayload.compress(json);
            var imported = BbModelLoader.load(compressed);
            List<DoorPart> detected = detectGroups(json);
            clips = imported.animations();
            animationClip = "";
            var playable = clips.stream().filter(clip -> clip.unsupported().isEmpty()).toList();
            if (playable.size() == 1) selectClip(playable.getFirst());
            modelOffset = DoorVec3.ZERO;
            modelRotation = DoorVec3.ZERO;
            modelName = path.getFileName().toString();
            modelData = compressed;
            if (!detected.isEmpty()) {
                parts.clear();
                parts.addAll(detected);
                selectedPart = 0;
            }
            status = Component.translatable("gui.omiyadoors.import_ok", modelName);
            statusColor = 0xFF80D4A0;
            buildWidgets();
            updatePreview();
        } catch (Exception exception) {
            String message = exception.getMessage() == null ? exception.getClass().getSimpleName() : exception.getMessage();
            status = Component.translatable("gui.omiyadoors.import_failed", message);
            statusColor = 0xFFFF8585;
        }
    }

    private void selectClip(BbAnimation clip) {
        animationClip = clip.id();
        durationTicks = Math.clamp(Math.round(clip.seconds() * 20), 1, DoorDefinition.MAX_DURATION);
    }

    private boolean isUntouchedDefaultParts() {
        return parts.size() == 1 && parts.getFirst().modelGroup().equals("root");
    }

    private static List<DoorPart> detectGroups(String json) {
        List<GroupInfo> groups = new ArrayList<>();
        JsonObject root = JsonParser.parseString(json).getAsJsonObject();
        JsonArray outliner = root.has("outliner") && root.get("outliner").isJsonArray()
            ? root.getAsJsonArray("outliner") : new JsonArray();
        collectGroups(outliner, -1, groups, catalogGroups(root));
        if (groups.isEmpty() && root.has("elements") && root.get("elements").isJsonArray()) {
            JsonArray elements = root.getAsJsonArray("elements");
            for (JsonElement element : elements) {
                if (!element.isJsonObject() || groups.size() >= DoorDefinition.MAX_PARTS) continue;
                JsonObject object = element.getAsJsonObject();
                String name = object.has("name") ? object.get("name").getAsString() : "Part " + (groups.size() + 1);
                String uuid = object.has("uuid") ? object.get("uuid").getAsString() : name;
                DoorVec3 origin = readVector(object.get("origin"));
                groups.add(new GroupInfo(name, uuid, -1, origin));
            }
        }
        java.util.Map<String, Integer> nameCounts = new java.util.HashMap<>();
        for (GroupInfo group : groups) nameCounts.merge(group.name, 1, Integer::sum);
        List<DoorPart> result = new ArrayList<>();
        for (GroupInfo group : groups) {
            String alias = nameCounts.getOrDefault(group.name, 0) > 1 && !group.uuid.isBlank()
                ? group.uuid : group.name;
            result.add(new DoorPart(group.name, alias, group.parent, group.origin,
                DoorVec3.ZERO, DoorVec3.ZERO, DoorVec3.ZERO,
                group.parent < 0 ? new DoorVec3(0.0F, 90.0F, 0.0F) : DoorVec3.ZERO));
        }
        return result;
    }

    private static java.util.Map<String, JsonObject> catalogGroups(JsonObject root) {
        java.util.Map<String, JsonObject> catalog = new java.util.LinkedHashMap<>();
        if (root.has("groups") && root.get("groups").isJsonArray()) {
            for (JsonElement value : root.getAsJsonArray("groups")) {
                if (!value.isJsonObject()) continue;
                JsonObject object = value.getAsJsonObject();
                if (object.has("uuid")) catalog.put(object.get("uuid").getAsString(), object);
            }
        }
        return catalog;
    }

    private static void collectGroups(JsonArray entries, int parent, List<GroupInfo> result,
                                      java.util.Map<String, JsonObject> catalog) {
        for (JsonElement element : entries) {
            if (!element.isJsonObject() || result.size() >= DoorDefinition.MAX_PARTS) continue;
            JsonObject group = element.getAsJsonObject();
            if (!group.has("children")) continue;
            String uuid = group.has("uuid") && group.get("uuid").isJsonPrimitive()
                ? group.get("uuid").getAsString() : "";
            JsonObject body = catalog.getOrDefault(uuid, group);
            String name = body.has("name") ? body.get("name").getAsString()
                : (group.has("name") ? group.get("name").getAsString() : "Part " + (result.size() + 1));
            DoorVec3 origin = readVector(body.has("origin") ? body.get("origin") : group.get("origin"));
            int index = result.size();
            result.add(new GroupInfo(name, uuid, parent, origin));
            if (group.get("children").isJsonArray()) {
                collectGroups(group.getAsJsonArray("children"), index, result, catalog);
            }
        }
    }

    private static DoorVec3 readVector(JsonElement element) {
        if (element == null || !element.isJsonArray() || element.getAsJsonArray().size() < 3) return DoorVec3.ZERO;
        JsonArray array = element.getAsJsonArray();
        return new DoorVec3(array.get(0).getAsFloat(), array.get(1).getAsFloat(), array.get(2).getAsFloat());
    }

    @Override
    public void onFilesDrop(List<Path> paths) {
        if (!paths.isEmpty()) importModel(paths.getFirst());
    }

    @Override
    public void tick() {
        super.tick();
        if (playing) {
            double cycle = Math.max(2.0D, durationTicks * 2.0D * 50.0D);
            double phase = Math.floorMod(System.currentTimeMillis() - previewEpoch, (long) cycle) / cycle;
            previewLinear = phase < 0.5D ? phase * 2.0D : (1.0D - phase) * 2.0D;
            if (previewSlider != null) previewSlider.setProgress(previewLinear);
            updatePreview();
        }
        pollMovementKeys();
    }

    public boolean isTyping() {
        return getFocused() instanceof EditBox box && box.canConsumeInput();
    }

    private boolean typing() {
        return isTyping();
    }

    private boolean insidePanel(double mouseX, double mouseY) {
        return insideMainPanel(mouseX, mouseY) || insideKeysPanel(mouseX, mouseY);
    }

    private boolean insideMainPanel(double mouseX, double mouseY) {
        return mouseX >= panelX && mouseX <= panelX + panelWidth
            && mouseY >= panelY && mouseY <= panelY + overlayBottom() - 4;
    }

    private boolean insideKeysPanel(double mouseX, double mouseY) {
        return mouseX >= keysPanelX && mouseX <= keysPanelX + keysPanelWidth
            && mouseY >= keysPanelY && mouseY <= keysPanelY + keysOverlayBottom() - 4;
    }

    private void pollMovementKeys() {
        if (minecraft == null || minecraft.options == null || typing()) return;
        long window = minecraft.getWindow().getWindow();
        hold(minecraft.options.keyUp, window);
        hold(minecraft.options.keyDown, window);
        hold(minecraft.options.keyLeft, window);
        hold(minecraft.options.keyRight, window);
        hold(minecraft.options.keyJump, window);
        if (dragHit == null) hold(minecraft.options.keySprint, window);
    }

    private static void hold(KeyMapping mapping, long window) {
        InputConstants.Key key = mapping.getKey();
        if (key.getType() != InputConstants.Type.KEYSYM) return;
        KeyMapping.set(key, InputConstants.isKeyDown(window, key.getValue()));
    }

    @Override
    public void renderBackground(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        // Keep the world visible: the edited block itself is the live 3D viewport.
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        int height = overlayBottom();
        int x0 = panelX;
        int y0 = panelY;
        int x1 = panelX + panelWidth;
        int y1 = panelY + height - 4;
        graphics.fill(x0 + 2, y0 + 2, x1 + 2, y1 + 2, 0x66000000);
        graphics.fill(x0, y0, x1, y1, 0xE2181C22);
        graphics.fill(x0, y0, x1, y0 + 14, 0xFF1E3A3D);
        graphics.fill(x0, y0, x0 + 2, y1, 0xFF4EA1A8);
        graphics.drawString(this.font, this.title, x0 + 6, y0 + 3, 0xFFE8F4F4, false);
        int kx0 = keysPanelX;
        int ky0 = keysPanelY;
        int ky1 = keysPanelY + keysOverlayBottom() - 4;
        int kx1 = keysPanelX + keysPanelWidth;
        graphics.fill(kx0 + 2, ky0 + 2, kx1 + 2, ky1 + 2, 0x66000000);
        graphics.fill(kx0, ky0, kx1, ky1, 0xE2181C22);
        graphics.fill(kx0, ky0, kx1, ky0 + 14, 0xFF1E3A3D);
        graphics.fill(kx0, ky0, kx0 + 2, ky1, 0xFF4EA1A8);
        if (selectedKey < currentPart().keys().size() - 1) {
            drawCurve(graphics, kx(6), ky(196), keysInner(), 36);
        }
        for (Label label : labels) graphics.drawString(this.font, label.text, label.x, label.y, label.color, false);
        for (Label label : keyLabels) graphics.drawString(this.font, label.text, label.x, label.y, label.color, false);
        if (!status.getString().isEmpty()) {
            graphics.drawString(this.font, status, x0 + 6, y1 - 50, statusColor, false);
        }
        if (tab == Tab.CURVE) drawCurve(graphics, px(8), py(122), 204, 48);
        super.render(graphics, mouseX, mouseY, partialTick);
        if (minecraft != null && minecraft.level != null && dragHit == null && animationClip.isEmpty()) {
            DoorGizmo.Hit hover = DoorGizmo.pick(pos, minecraft.level.getBlockState(pos), workingDefinition(),
                selectedPart, previewLinear, gizmoMode, mouseX, mouseY);
            DoorPreviewState.hoverAxis(hover == null ? -1 : hover.axis());
        }
    }

    private int overlayBottom() {
        return switch (tab) {
            case GENERAL -> clips.isEmpty() ? 230 : 248;
            case TRANSFORM -> 192;
            case PARTS -> 220;
            case CURVE -> 214;
            case SOUND -> 234;
        };
    }

    private int keysOverlayBottom() {
        return 232;
    }

    private static String trim(String value, int max) {
        if (value == null || value.isBlank()) return "-";
        return value.length() <= max ? value : value.substring(0, max - 1) + "…";
    }

    private void drawCurve(GuiGraphics graphics, int x, int y, int width, int height) {
        graphics.fill(x, y, x + width, y + height, 0xA50A0D11);
        graphics.hLine(x, x + width, y + height, 0xFF66727C);
        graphics.vLine(x, y, y + height, 0xFF66727C);
        BezierCurve curve = currentKey().curve();
        for (int i = 0; i <= width; i++) {
            double p = i / (double) Math.max(1, width);
            double value = Math.max(0.0D, Math.min(1.0D, curve.apply(p)));
            int py = y + height - (int) Math.round(value * height);
            graphics.fill(x + i, py, x + i + 2, py + 2, 0xFF62D3D7);
        }
    }

    @Override
    public void onClose() {
        releaseMovementKeys();
        DoorPreviewState.end(pos);
        super.onClose();
    }

    @Override
    public void removed() {
        releaseMovementKeys();
        DoorPreviewState.end(pos);
        super.removed();
    }

    private void releaseMovementKeys() {
        if (minecraft == null || minecraft.options == null) return;
        KeyMapping.set(minecraft.options.keyUp.getKey(), false);
        KeyMapping.set(minecraft.options.keyDown.getKey(), false);
        KeyMapping.set(minecraft.options.keyLeft.getKey(), false);
        KeyMapping.set(minecraft.options.keyRight.getKey(), false);
        KeyMapping.set(minecraft.options.keyJump.getKey(), false);
        KeyMapping.set(minecraft.options.keySprint.getKey(), false);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == 256) {
            onClose();
            return true;
        }
        if (typing()) return super.keyPressed(keyCode, scanCode, modifiers);
        return false;
    }

    @Override
    public boolean keyReleased(int keyCode, int scanCode, int modifiers) {
        if (typing()) return super.keyReleased(keyCode, scanCode, modifiers);
        return false;
    }

    @Override
    public boolean charTyped(char codePoint, int modifiers) {
        return typing() && super.charTyped(codePoint, modifiers);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == 0 && mouseX >= panelX && mouseX <= panelX + panelWidth
            && mouseY >= panelY && mouseY <= panelY + 14) {
            draggingPanel = true;
            lastDragX = mouseX;
            lastDragY = mouseY;
            return true;
        }
        if (button == 0 && mouseX >= keysPanelX && mouseX <= keysPanelX + keysPanelWidth
            && mouseY >= keysPanelY && mouseY <= keysPanelY + 14) {
            draggingKeysPanel = true;
            lastDragX = mouseX;
            lastDragY = mouseY;
            return true;
        }
        if (super.mouseClicked(mouseX, mouseY, button)) return true;
        if (!insidePanel(mouseX, mouseY)) setFocused(null);
        if (button == 1 && !insidePanel(mouseX, mouseY)) {
            looking = true;
            lastDragX = mouseX;
            lastDragY = mouseY;
            return true;
        }
        if (button == 0 && minecraft != null && minecraft.level != null && animationClip.isEmpty() && !insidePanel(mouseX, mouseY)) {
            DoorGizmo.Hit hit = DoorGizmo.pick(pos, minecraft.level.getBlockState(pos), workingDefinition(),
                selectedPart, previewLinear, gizmoMode, mouseX, mouseY);
            if (hit != null) {
                dragHit = DoorGizmo.withStart(hit, DoorGizmo.captureStart(currentPart(), gizmoMode, selectedKey));
                lastDragX = mouseX;
                lastDragY = mouseY;
                playing = false;
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (draggingPanel && button == 0) {
            int nx = (int) Math.max(0, Math.min(this.width - panelWidth, panelX + mouseX - lastDragX));
            int ny = (int) Math.max(0, Math.min(this.height - 80, panelY + mouseY - lastDragY));
            shift(mainWidgets, labels, nx - panelX, ny - panelY);
            panelX = nx;
            panelY = ny;
            lastDragX = mouseX;
            lastDragY = mouseY;
            return true;
        }
        if (draggingKeysPanel && button == 0) {
            int nx = (int) Math.max(0, Math.min(this.width - keysPanelWidth, keysPanelX + mouseX - lastDragX));
            int ny = (int) Math.max(0, Math.min(this.height - 80, keysPanelY + mouseY - lastDragY));
            shift(keyWidgets, keyLabels, nx - keysPanelX, ny - keysPanelY);
            keysPanelX = nx;
            keysPanelY = ny;
            lastDragX = mouseX;
            lastDragY = mouseY;
            return true;
        }
        if (looking && button == 1 && minecraft != null && minecraft.player != null) {
            double sensitivity = minecraft.options.sensitivity().get() * 0.6D + 0.2D;
            double scale = sensitivity * sensitivity * sensitivity * 8.0D;
            double invert = minecraft.options.invertYMouse().get() ? -1.0D : 1.0D;
            minecraft.player.turn(dragX * scale, dragY * scale * invert);
            return true;
        }
        if (dragHit != null && button == 0) {
            boolean fine = hasShiftDown();
            replacePart(DoorGizmo.applyRayDrag(currentPart(), dragHit, selectedKey, mouseX, mouseY, fine));
            lastDragX = mouseX;
            lastDragY = mouseY;
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        boolean draggedGizmo = dragHit != null;
        dragHit = null;
        draggingPanel = false;
        draggingKeysPanel = false;
        looking = false;
        orbitingPreview = false;
        if (draggedGizmo) buildWidgets();
        return super.mouseReleased(mouseX, mouseY, button);
    }

    private static void shift(List<AbstractWidget> widgets, List<Label> movedLabels, int dx, int dy) {
        if (dx == 0 && dy == 0) return;
        for (AbstractWidget widget : widgets) {
            widget.setX(widget.getX() + dx);
            widget.setY(widget.getY() + dy);
        }
        for (Label label : movedLabels) {
            label.x += dx;
            label.y += dy;
        }
    }

    private Component playLabel() {
        return Component.translatable(playing ? "gui.omiyadoors.pause" : "gui.omiyadoors.play");
    }

    private Component activationLabel() {
        return Component.translatable("gui.omiyadoors.activation." + activationMode.name().toLowerCase(Locale.ROOT));
    }

    private Component curveLabel() {
        return Component.translatable("gui.omiyadoors.curve." + curvePreset.name().toLowerCase(Locale.ROOT));
    }

    private Component gizmoLabel() {
        return Component.translatable("gui.omiyadoors.gizmo." + gizmoMode.name().toLowerCase(Locale.ROOT));
    }

    private Component poseLabel() {
        return Component.translatable(editOpen ? "gui.omiyadoors.edit_open" : "gui.omiyadoors.edit_closed");
    }

    private void layoutPreviewBox() {
        previewBoxW = 0;
    }

    private boolean insidePreview(double mouseX, double mouseY) {
        return mouseX >= panelX && mouseX <= panelX + panelWidth - 8
            && mouseY >= panelY && mouseY <= panelY + overlayBottom() - 4;
    }

    private Component parentLabel(int parent) {
        return parent < 0 || parent >= parts.size()
            ? Component.translatable("gui.omiyadoors.parent.none")
            : Component.literal((parent + 1) + ": " + parts.get(parent).name());
    }

    private int partParentNext(int current) {
        if (selectedPart <= 0) return -1;
        return current >= selectedPart - 1 ? -1 : current + 1;
    }

    private int partDepth(int index) {
        int depth = 0;
        int parent = parts.get(index).parent();
        while (parent >= 0 && parent < index && depth < DoorDefinition.MAX_PARTS) {
            depth++;
            parent = parts.get(parent).parent();
        }
        return depth;
    }

    private static Component booleanLabel(boolean value) {
        return Component.translatable(value ? "options.on" : "options.off");
    }

    private void applyPresetValues() {
        BezierCurve preset = new BezierCurve(curvePreset, curveX1, curveY1, curveX2, curveY2);
        curveX1 = preset.x1();
        curveY1 = preset.y1();
        curveX2 = preset.x2();
        curveY2 = preset.y2();
    }

    private void label(int x, int y, String key) {
        labels.add(new Label(x, y, Component.translatable(key), 0xFFD7DCE2));
    }

    private static Integer parseInt(String text) {
        try { return Integer.parseInt(text.trim()); }
        catch (RuntimeException ignored) { return null; }
    }

    private static Double parseDouble(String text) {
        try {
            double value = Double.parseDouble(text.trim());
            return Double.isFinite(value) ? value : null;
        } catch (RuntimeException ignored) { return null; }
    }

    private static String format(double value) {
        if (Math.rint(value) == value) return Long.toString(Math.round(value));
        return String.format(Locale.ROOT, "%.4f", value).replaceAll("0+$", "").replaceAll("\\.$", "");
    }

    private static DoorPart withName(DoorPart part, String value) {
        return new DoorPart(value, part.modelGroup(), part.parent(), part.pivot(), part.closedPosition(),
            part.openPosition(), part.closedRotation(), part.openRotation(),
            part.attachedModelName(), part.attachedModel());
    }

    private static DoorPart withGroup(DoorPart part, String value) {
        return new DoorPart(part.name(), value, part.parent(), part.pivot(), part.closedPosition(),
            part.openPosition(), part.closedRotation(), part.openRotation(),
            part.attachedModelName(), part.attachedModel());
    }

    private static DoorPart withParent(DoorPart part, int value) {
        return new DoorPart(part.name(), part.modelGroup(), value, part.pivot(), part.closedPosition(),
            part.openPosition(), part.closedRotation(), part.openRotation(),
            part.attachedModelName(), part.attachedModel());
    }

    private static DoorPart copy(DoorPart part, DoorVec3 pivot, DoorVec3 closedPosition, DoorVec3 openPosition,
                                 DoorVec3 closedRotation, DoorVec3 openRotation) {
        return new DoorPart(part.name(), part.modelGroup(), part.parent(), pivot, closedPosition, openPosition,
            closedRotation, openRotation, part.attachedModelName(), part.attachedModel());
    }

    private static DoorPart withAttached(DoorPart part, String name, byte[] data) {
        return new DoorPart(part.name(), part.modelGroup(), part.parent(), part.pivot(), part.closedPosition(),
            part.openPosition(), part.closedRotation(), part.openRotation(), name, data);
    }

    private static final class Label {
        private int x;
        private int y;
        private final Component text;
        private final int color;

        private Label(int x, int y, Component text, int color) {
            this.x = x;
            this.y = y;
            this.text = text;
            this.color = color;
        }
    }
    private record GroupInfo(String name, String uuid, int parent, DoorVec3 origin) {}

    private final class KeySoundSlider extends AbstractSliderButton {
        private final boolean volume;

        private KeySoundSlider(int x, int y, int width, boolean volume, double value) {
            super(x, y, width, 16, Component.empty(), Math.max(0.0D, Math.min(1.0D, value)));
            this.volume = volume;
            updateMessage();
        }

        @Override
        protected void updateMessage() {
            DoorSound current = currentKey().sound();
            if (volume) {
                setMessage(Component.translatable("gui.omiyadoors.sound_volume",
                    String.format(Locale.ROOT, "%.2f", current.volume())));
            } else {
                setMessage(Component.translatable("gui.omiyadoors.sound_pitch",
                    String.format(Locale.ROOT, "%.2f", current.pitch())));
            }
        }

        @Override
        protected void applyValue() {
            DoorSound current = currentKey().sound();
            DoorSound updated = volume
                ? new DoorSound(current.name(), current.data(), (float) (value * 2.0D), current.pitch())
                : new DoorSound(current.name(), current.data(), current.volume(), 0.5F + (float) value * 1.5F);
            replacePart(currentPart().withKey(selectedKey, currentKey().withSound(updated)));
            updateMessage();
        }
    }

    private final class SoundSlider extends AbstractSliderButton {
        private final boolean volume;
        private final boolean open;

        private SoundSlider(int x, int y, int width, boolean volume, boolean open, double value) {
            super(x, y, width, 20, Component.empty(), Math.max(0.0D, Math.min(1.0D, value)));
            this.volume = volume;
            this.open = open;
            updateMessage();
        }

        @Override
        protected void updateMessage() {
            DoorSound current = open ? openSound : closeSound;
            if (volume) {
                setMessage(Component.translatable("gui.omiyadoors.sound_volume",
                    String.format(Locale.ROOT, "%.2f", current.volume())));
            } else {
                setMessage(Component.translatable("gui.omiyadoors.sound_pitch",
                    String.format(Locale.ROOT, "%.2f", current.pitch())));
            }
        }

        @Override
        protected void applyValue() {
            DoorSound current = open ? openSound : closeSound;
            DoorSound updated = volume
                ? new DoorSound(current.name(), current.data(), (float) (value * 2.0D), current.pitch())
                : new DoorSound(current.name(), current.data(), current.volume(), 0.5F + (float) value * 1.5F);
            if (open) openSound = updated;
            else closeSound = updated;
            updateMessage();
        }
    }

    private final class PreviewSlider extends AbstractSliderButton {
        private PreviewSlider(int x, int y, int width, int height, double value) {
            super(x, y, width, height, Component.empty(), value);
            updateMessage();
        }

        @Override
        protected void updateMessage() {
            setMessage(Component.literal(String.format(Locale.ROOT, "%.0f%%", value * 100.0D)));
        }

        @Override
        protected void applyValue() {
            previewLinear = value;
            playing = false;
            updatePreview();
        }

        private void setProgress(double progress) {
            value = Math.max(0.0D, Math.min(1.0D, progress));
            updateMessage();
        }
    }
}
