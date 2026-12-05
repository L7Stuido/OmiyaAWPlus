package moe.plushie.armourers_workshop.builder.client.gui.advancedbuilder.panel;

import com.apple.library.coregraphics.CGRect;
import com.apple.library.foundation.NSString;
import com.apple.library.uikit.UIButton;
import com.apple.library.uikit.UIColor;
import com.apple.library.uikit.UIControl;
import com.apple.library.uikit.UIImage;
import com.apple.library.uikit.UIMenuController;
import com.apple.library.uikit.UIMenuItem;
import com.apple.library.uikit.UIView;
import com.google.common.base.Objects;
import moe.plushie.armourers_workshop.builder.client.gui.advancedbuilder.document.DocumentEditor;
import moe.plushie.armourers_workshop.builder.client.gui.advancedbuilder.document.DocumentMinimapView;
import moe.plushie.armourers_workshop.builder.client.gui.advancedbuilder.document.DocumentTypeListView;
import moe.plushie.armourers_workshop.builder.client.gui.widget.DrawerToolbar;
import moe.plushie.armourers_workshop.core.client.gui.widget.TreeNode;
import moe.plushie.armourers_workshop.core.client.gui.widget.TreeView;
import moe.plushie.armourers_workshop.core.client.gui.widget.TreeViewDelegate;
import moe.plushie.armourers_workshop.core.skin.serializer.document.SkinDocumentNode;
import moe.plushie.armourers_workshop.core.skin.serializer.document.SkinDocumentType;
import moe.plushie.armourers_workshop.core.skin.serializer.document.SkinDocumentTypes;
import moe.plushie.armourers_workshop.core.skin.part.SkinPartTypes;
import moe.plushie.armourers_workshop.init.ModTextures;
import net.minecraft.nbt.CompoundTag;

import java.util.ArrayList;
import java.util.Collection;

// /----------------------\
// | [v] general - outfit |
// |----------------------|
// | v []root             |
// | | > []child          |
// | | v []child          |
// | |     []child        |
// \----------------------/
// /----------------------\
// | [v] [ name ]         |
// |----------------------|
// | properties           |
// |  [x] mirror          |
// |  [x] enabled         |
// |                      |
// | transform            |
// |   location x [ - ]   |
// |            y [ - ]   |
// |            z [ - ]   |
// |   rotation x [ - ]   |
// |            y [ - ]   |
// |            z [ - ]   |
// |      scale x [ 1 ]   |
// |            y [ 1 ]   |
// |            z [ 1 ]   |
// \----------------------/
public class AdvancedRightCardPanel extends UIView implements TreeViewDelegate {


    private final DocumentMinimapView minimapView = new DocumentMinimapView(new CGRect(0, 0, 200, 200));
    private final DocumentTypeListView typeListView = new DocumentTypeListView(new CGRect(0, 0, 200, 16));

    private final DrawerToolbar rightToolbar = new DrawerToolbar(new CGRect(0, 0, 200, 480));
    private final UIButton doorEditorButton = new UIButton(CGRect.ZERO);
    private final BuilderTransferRow transferRow = new BuilderTransferRow(this::setNeedsLayout);

    private final ArrayList<AdvancedPanel> allPanels = new ArrayList<>();

    private SkinDocumentNode selectedNode;
    private final DocumentEditor editor;

    public AdvancedRightCardPanel(DocumentEditor editor, CGRect frame) {
        super(frame);
        this.editor = editor;
        this.init();
        this.setup(frame);
    }

    private void init() {
    }

    private void setup(CGRect rect) {
        float h1 = rect.height * 0.35f;
        float h2 = rect.height * 0.65f;

        var image = UIImage.of(ModTextures.ADVANCED_SKIN_BUILDER).uv(24, 24).fixed(24, 24).clip(4, 4, 4, 4).build();

        var bg1 = new UIView(bounds().insetBy(4, 4, h2, 4));
        bg1.setContents(image);
        bg1.setAutoresizingMask(AutoresizingMask.flexibleWidth | AutoresizingMask.flexibleBottomMargin);
        addSubview(bg1);

        typeListView.setFrame(new CGRect(0, 0, bg1.bounds().width(), 20));
        typeListView.setMaxRows(16);
        typeListView.setAutoresizingMask(AutoresizingMask.flexibleWidth | AutoresizingMask.flexibleBottomMargin);
        typeListView.addTarget(this, UIControl.Event.VALUE_CHANGED, (self, it) -> {
            SkinDocumentType type = self.typeListView.selectedType();
            if (type != null) {
                self.editor.changeTypeAction(type);
            }
        });
        typeListView.reloadData();
        bg1.insertViewAtIndex(typeListView, 0);

        minimapView.setFrame(bg1.bounds().insetBy(20, 0, 0, 0));
        minimapView.setAutoresizingMask(AutoresizingMask.flexibleWidth | AutoresizingMask.flexibleHeight);
        minimapView.setDelegate(this);
        bg1.insertViewAtIndex(minimapView, 0);

        var bg2 = new UIView(bounds().insetBy(h1 + 4, 4, 4, 4));
        bg2.setAutoresizingMask(AutoresizingMask.flexibleWidth | AutoresizingMask.flexibleHeight);
        bg2.setContents(image);
        addSubview(bg2);

        rightToolbar.setFrame(bg2.bounds().insetBy(0, 0, 0, 0));
        rightToolbar.setAutoresizingMask(AutoresizingMask.flexibleWidth | AutoresizingMask.flexibleHeight);
        bg2.addSubview(rightToolbar);
        doorEditorButton.setTitle(new NSString("车门"), UIControl.State.ALL);
        doorEditorButton.setTitleColor(UIColor.WHITE, UIControl.State.ALL);
        doorEditorButton.setBackgroundColor(UIColor.of(0xff393939));
        doorEditorButton.addTarget(this, UIControl.Event.MOUSE_LEFT_DOWN, (self, sender) ->
                BuilderDoorPanel.open(self.editor, self));
        doorEditorButton.setHidden(true);
        bg2.addSubview(doorEditorButton);
        bg2.addSubview(transferRow);
        editor.connector().addListener(node -> updateDoorEntry(node));

        addRightPanel(new AdvancedGeneralPanel(editor));
        addRightPanel(new AdvancedSettingPanel(editor));
        addRightPanel(new AdvancedBonePanel(editor));
    }

    private void updateDoorEntry(SkinDocumentNode node) {
        boolean visible = editor.document().type() == SkinDocumentTypes.BLOCK;
        while (node != null && node.type() != SkinPartTypes.ADVANCED_FLOAT) {
            node = node.parent();
        }
        doorEditorButton.setHidden(!visible || node == null);
        layoutDoorEntry();
    }

    @Override
    public void layoutSubviews() {
        super.layoutSubviews();
        var area=bounds();
        float split=area.height*.35f;
        typeListView.superview().setFrame(area.insetBy(4,4,area.height-split,4));
        rightToolbar.superview().setFrame(area.insetBy(split+4,4,4,4));
        layoutDoorEntry();
    }

    private void layoutDoorEntry() {
        if (rightToolbar.superview() == null) return;
        var frame = rightToolbar.superview().bounds();
        float reserved = doorEditorButton.isHidden() ? 0 : 24;
        float progress = Math.min(transferRow.preferredHeight(), Math.max(0,frame.height - reserved));
        rightToolbar.setFrame(new CGRect(0, 0, frame.width, Math.max(0, frame.height - reserved - progress)));
        doorEditorButton.setFrame(new CGRect(4, Math.max(0, frame.height - 20 - progress), BuilderDoorPanel.textWidth("车门"), 15));
        transferRow.setFrame(new CGRect(0, frame.height - progress, frame.width, progress));
    }

    @Override
    public void treeViewDidSelect(TreeView treeView, TreeNode nodeView) {
        SkinDocumentNode node = (SkinDocumentNode) nodeView.contents();
        if (Objects.equal(this.selectedNode, node)) {
            return;
        }
        this.selectedNode = node;
        this.editor.connector().update(node);
    }

    @Override
    public Collection<UIMenuItem> treeViewShouldShowMenuForNode(TreeView treeView, TreeNode nodeView) {
        var node = (SkinDocumentNode) nodeView.contents();
        return editor.getNodeMenuItems(node, treeView);
    }

    public void documentDidUpdateNode(SkinDocumentNode node, CompoundTag tag) {
        if (Objects.equal(this.selectedNode, node)) {
            this.editor.connector().update(node);
        }
    }

    protected void addRightPanel(AdvancedPanel panel) {
        var barItem = panel.barItem();
        panel.setFrame(rightToolbar.bounds());
        panel.sizeToFit();
        rightToolbar.addPage(panel, barItem);
        allPanels.add(panel);
    }

    public void setMenuController(UIMenuController menuController) {
        this.minimapView.setMenuController(menuController);
    }

    public UIMenuController menuController() {
        return this.minimapView.menuController();
    }

    public DocumentMinimapView minimapView() {
        return minimapView;
    }

    public DocumentTypeListView typeListView() {
        return typeListView;
    }
}
