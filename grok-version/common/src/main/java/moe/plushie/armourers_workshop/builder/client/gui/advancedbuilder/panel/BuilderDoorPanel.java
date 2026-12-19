package moe.plushie.armourers_workshop.builder.client.gui.advancedbuilder.panel;

import com.apple.library.coregraphics.CGRect;
import com.apple.library.coregraphics.CGSize;
import com.apple.library.coregraphics.CGAffineTransform;
import com.apple.library.foundation.NSString;
import com.apple.library.uikit.*;
import moe.plushie.armourers_workshop.builder.client.gui.advancedbuilder.AdvancedBuilderWindow;
import moe.plushie.armourers_workshop.builder.client.gui.advancedbuilder.document.DocumentEditor;
import moe.plushie.armourers_workshop.core.client.gui.widget.BaseDialog;
import moe.plushie.armourers_workshop.core.client.gui.widget.ClientMenuScreen;
import moe.plushie.armourers_workshop.core.client.gui.widget.MenuWindow;
import moe.plushie.armourers_workshop.core.menu.ContainerMenu;
import moe.plushie.armourers_workshop.core.skin.Skin;
import moe.plushie.armourers_workshop.core.skin.SkinLoader;
import moe.plushie.armourers_workshop.core.skin.door.IntegratedDoorCatalog;
import moe.plushie.armourers_workshop.core.skin.door.IntegratedDoorSnapshot;
import moe.plushie.armourers_workshop.core.skin.door.IntegratedDoorSample;
import net.minecraft.core.BlockPos;
import moe.plushie.armourers_workshop.core.skin.door.IntegratedDoorCatalog.Door;
import moe.plushie.armourers_workshop.core.skin.door.IntegratedDoorCatalog.Role;
import moe.plushie.armourers_workshop.core.skin.property.SkinProperties;
import moe.plushie.armourers_workshop.core.skin.property.SkinProperty;
import moe.plushie.armourers_workshop.core.skin.serializer.document.SkinDocumentNode;
import moe.plushie.armourers_workshop.init.ModTextures;
import net.minecraft.client.Minecraft;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;

import java.util.*;
import java.util.function.Consumer;

/** Edits a detached copy until the player explicitly saves it to the document or vehicle. */
public class BuilderDoorPanel extends BaseDialog {
    private static final SkinProperty<Object> CONFIG = SkinProperty.normal(IntegratedDoorCatalog.CONFIG, "");
    private final UIScrollView scroll;
    private final List<UIView> controls = new ArrayList<>();
    private final UILabel status;
    private final UIButton saveButton, cancelButton;
    private final UIButton[] tabs = new UIButton[3];
    private AdvancedBuilderWindow builder;
    private final Consumer<CompoundTag> save;
    private final CompoundTag draft;
    private final BuilderDoorPreview preview;
    private final List<Door> doors = new ArrayList<>();
    private final Map<String, Skin> sources = new LinkedHashMap<>();
    private int selected;
    private String groupId = "";
    private String preferred;
    private int page;
    private float top;
    private int loading;
    private boolean failedLoad;
    private boolean closed;
    private BlockPos placedPosition;

    public static void open(DocumentEditor editor, UIView sender) {
        if (!(sender.window() instanceof AdvancedBuilderWindow window)) return;
        if (window.hasDoorPanel()) return;
        var panel = new BuilderDoorPanel(IntegratedDoorSnapshot.readTag(editor.document().properties()), "", tag -> {
            editor.beginEditing();
            try { editor.document().put(CONFIG, IntegratedDoorSnapshot.encodedConfig(tag.toString())); }
            finally { editor.endEditing(); }
        }, new BuilderDoorPreview(editor, window.doorCamera()));
        panel.builder=window;
        window.showDoorPanel(panel);
        var ids = new LinkedHashSet<String>();
        if (editor.document().animations() != null) {
            editor.document().animations().forEach(animation -> ids.add(animation.descriptor().identifier()));
        }
        collectSources(editor.document().root(), ids);
        ids.remove("");
        panel.loading = ids.size();
        panel.refresh();
        for (String id : ids) {
            SkinLoader.getInstance().loadSkin(id, (skin, error) -> Minecraft.getInstance().execute(() -> {
                if (panel.closed || sender.window() != window) return;
                if (skin != null) panel.addSkin(skin);
                else panel.failedLoad = true;
                if (--panel.loading == 0) panel.refresh();
            }));
        }
    }

    private static void collectSources(SkinDocumentNode node, Set<String> ids) {
        if (!node.skin().isEmpty()) ids.add(node.skin().identifier());
        node.children().forEach(child -> collectSources(child, ids));
    }

    public static void openPlaced(Skin skin, CompoundTag config, String preferredDoor, Consumer<CompoundTag> save) {
        openPlaced(skin,config,preferredDoor,null,save);
    }

    public static void openPlaced(Skin skin, CompoundTag config, String preferredDoor, BlockPos pos, Consumer<CompoundTag> save) {
        var title = Component.literal("车门设置");
        var window = new MenuWindow<ContainerMenu>(ClientMenuScreen.createEmptyMenu(), ClientMenuScreen.createEmptyInventory(), new NSString(title)) {
            @Override public void init() {
                super.init();
                inventoryView.removeFromSuperview();
                titleView.removeFromSuperview();
                var panel = new BuilderDoorPanel(config, preferredDoor, save, null);
                panel.placedPosition = pos;
                panel.addSkin(skin);
                panel.refresh();
                panel.showInView(this, () -> Minecraft.getInstance().setScreen(null));
            }
        };
        Minecraft.getInstance().setScreen(new ClientMenuScreen(window, title));
    }

    private BuilderDoorPanel(CompoundTag config, String preferred, Consumer<CompoundTag> save, BuilderDoorPreview preview) {
        super(new CGRect(0,0,preview == null ? 208 : 200,235));
        this.preferred = preferred;
        this.save = save;
        this.draft = config.copy();
        this.preview = preview;
        setContents(null);
        setBackgroundColor(UIColor.of(0xff1d1d1d));
        setTitle(new NSString("整车车门"));
        titleLabel.setTextColor(UIColor.of(0xfff3deb1));
        titleLabel.setFrame(new CGRect(4,4,bounds().width-8,12));
        float width = bounds().width;
        String[] labels = {"门扇绑定","门集合","音效"};
        float x = 5;
        for (int i=0; i<labels.length; i++) {
            final int index = i;
            float w = textWidth(labels[i]);
            tabs[i] = button(labels[i],new CGRect(x,19,w,15),() -> {
                page=index; scrollToTop(); refresh();
            });
            addSubview(tabs[i]);
            x += w+3;
        }
        scroll = new UIScrollView(new CGRect(4,38,width-8,bounds().height-60));
        addSubview(scroll);
        status = label("",new CGRect(5,bounds().height-38,width-10,14));
        status.setBackgroundColor(UIColor.of(0xff1d1d1d));
        status.setTextColor(UIColor.of(0xffffcb83));
        status.setHidden(true);
        addSubview(status);
        saveButton = button("保存",new CGRect(5,bounds().height-19,textWidth("保存"),15),() -> {
            if (loading != 0 || failedLoad) { message("模型仍未完整载入，重新打开后再保存"); return; }
            if (doors.isEmpty()) { dismiss(); return; }
            save.accept(draft.copy());
            dismiss();
        });
        saveButton.setBackgroundColor(UIColor.of(0xff345949));
        addSubview(saveButton);
        cancelButton=button("取消",new CGRect(8+textWidth("保存"),bounds().height-19,textWidth("取消"),15),this::dismiss);
        addSubview(cancelButton);
    }

    @Override public void setHidden(boolean hidden) {
        super.setHidden(hidden);
        if (builder != null) builder.layoutDoorPanel();
    }

    @Override public void dismiss() {
        closed = true;
        if (preview != null) preview.close();
        if (builder != null) builder.closeDoorPanel();
        else super.dismiss();
    }

    public static CGRect pageFrame(CGSize screen,CGSize page,boolean builder) {
        if (builder) {
            float width=Math.min(100,screen.width);
            float height=Math.min(page.height*(width/page.width),screen.height*.46f);
            return new CGRect(screen.width-width,screen.height-height,width,height);
        }
        float scale=Math.min(1,Math.min((screen.width-8)/page.width,(screen.height-8)/page.height));
        float width=page.width*scale, height=page.height*scale;
        return new CGRect((screen.width-width)/2,(screen.height-height)/2,width,height);
    }

    @Override protected UIPopoverView makePopoverView() {
        var popover=new UIPopoverView() {
            @Override public void layoutSubviews() {
                super.layoutSubviews();
                var rect=pageFrame(bounds().size(),BuilderDoorPanel.this.bounds().size(),preview!=null);
                float scale=rect.width/BuilderDoorPanel.this.bounds().width;
                BuilderDoorPanel.this.setTransform(CGAffineTransform.createScale(scale,scale));
                BuilderDoorPanel.this.setCenter(new com.apple.library.coregraphics.CGPoint(rect.x+rect.width/2,rect.y+rect.height/2));
            }
            @Override public void keyDown(UIEvent event) {
                if(event.key().is(org.lwjgl.glfw.GLFW.GLFW_KEY_ESCAPE))BuilderDoorPanel.this.dismiss();
                else super.keyDown(event);
            }
        };
        if(preview!=null)popover.setBackgroundColor(UIColor.of(0));
        popover.setContentView(this);
        return popover;
    }

    private void addSkin(Skin skin) {
        for (var door : IntegratedDoorCatalog.from(skin)) {
            if (sources.putIfAbsent(door.id(), skin) == null) doors.add(door);
        }
        doors.sort(Comparator.comparing(Door::name).thenComparing(Door::id));
        for (int i = 0; i < doors.size(); i++) if (doors.get(i).id().equals(preferred)) selected = i;
    }

    private void refresh() {
        controls.forEach(UIView::removeFromSuperview);
        controls.clear();
        top = 0;
        for (int i=0;i<tabs.length;i++)
            tabs[i].setBackgroundColor(UIColor.of(i==page ? 0xff6a6029 : 0xff383838));
        if (loading > 0) textRow("正在载入模型…");
        else if (doors.isEmpty()) textRow(failedLoad ? "部分模型读取失败，请重新打开。" : "当前模型没有带门动画。");
        else {
            var door = doors.get(selected);
            row(door.name()+"   ▾", () -> pickDoor());
            if (page == 1) groupPage();
            else if (page == 2) soundPage(door);
            else doorPage(door);
        }
        finishList();
    }

    private void pickDoor() {
        clearRows();
        for (int i=0; i<doors.size(); i++) {
            int idx=i; var door=doors.get(i);
            row((idx==selected ? "✓ " : "")+door.name(), () -> {
                selected=idx; preferred=door.id(); scrollToTop(); refresh();
            });
        }
        finishList();
    }

    private void doorPage(Door door) {
        var config = child(child(draft,"doors"),door.id());
        if (door.needsReview()) textRow("请核对动画目标，并明确指定门扇或按钮");
        if (placedPosition != null) row("取得已保存的资源库样本", () -> IntegratedDoorSample.request(placedPosition));
        if (preview != null) {
            row("定位此门 / 预览动作", () -> previewDoor(door, config));
        }
        int duration=config.contains("durationTicks") ? config.getInt("durationTicks") : door.durationTicks();
        field("行程（刻，20 刻/秒）",String.valueOf(duration), value -> {
            int ticks = Integer.parseInt(value);
            if (ticks < 1 || ticks > 1200) throw new IllegalArgumentException("可用范围 1–1200 刻");
            config.putInt("durationTicks",ticks);
        });
        row("门夹暂停   "+on(config.getBoolean("pinch")), () -> {config.putBoolean("pinch",!config.getBoolean("pinch"));refresh();});
        var roles=child(config,"roles");
        textRow(door.openClip());
        for (var n : door.nodes()) {
            Role role = n.role();
            if (roles.contains(n.id())) {
                try { role=Role.valueOf(roles.getString(n.id())); } catch (IllegalArgumentException ignored) {}
            }
            Role[] choices={Role.LEAF,Role.BUTTON,Role.LINKAGE};
            Role current=role;
            row(n.name()+"   "+roleName(current), () -> {
                clearRows();
                for (Role r: choices) row(roleName(r), () -> {roles.putString(n.id(),r.name());refresh();});
                row("返回",this::refresh);
                finishList();
            });
        }
    }

    private void groupPage() {
        var groups=child(draft,"groups");
        if (!groups.contains(groupId)) groupId=groups.getAllKeys().stream().sorted().findFirst().orElse("");
        row("新增集合", () -> {
            groupId=UUID.randomUUID().toString();
            var group=child(groups,groupId);
            group.putString("name","新集合");
            group.putBoolean("manual",true);
            refresh();
        });
        if (groupId.isEmpty()) return;
        var group=groups.getCompound(groupId);
        row("集合   "+group.getString("name")+"   ▾", () -> {
            clearRows();
            for(String id:groups.getAllKeys().stream().sorted().toList()) row(groups.getCompound(id).getString("name"), () -> {groupId=id;refresh();});
            finishList();
        });
        field("名称",group.getString("name"), value -> {
            if(value.isBlank()) throw new IllegalArgumentException("请填写集合名称");
            group.putString("name",value.strip());
        });
        boolean manual = !group.contains("manual") || group.getBoolean("manual");
        row(manual ? "控制方式   允许手动" : "控制方式   仅统一控制", () -> {group.putBoolean("manual",!manual);refresh();});
        row("反转输入   "+on(group.getBoolean("inverted")), () -> {group.putBoolean("inverted",!group.getBoolean("inverted"));refresh();});
        var members=group.getList("doors",Tag.TAG_STRING);
        group.put("doors",members);
        for(var door:doors) {
            var id=StringTag.valueOf(door.id());
            String otherGroups=groups.getAllKeys().stream().filter(k -> !k.equals(groupId))
                    .map(groups::getCompound).filter(g -> g.getList("doors",Tag.TAG_STRING).contains(id))
                    .map(g -> g.getString("name")).sorted().collect(java.util.stream.Collectors.joining("、"));
            row((members.contains(id)?"☑ ":"☐ ")+door.name()+(otherGroups.isEmpty()?"":"   也在 "+otherGroups), () -> {
                if(members.contains(id)) members.remove(id); else members.add(id);
                refresh();
            });
        }
    }

    private void previewDoor(Door door, CompoundTag config) {
        preview.show(this, sources.get(door.id()), door, config);
    }

    void adjacentPreview(int offset) {
        selected=Math.floorMod(selected+offset,doors.size());
        var door=doors.get(selected);
        preferred=door.id();
        refresh();
        previewDoor(door,child(child(draft,"doors"),door.id()));
    }

    void editPreviewNode(Door door,String node) {
        var target=door.nodes().stream().filter(n -> n.id().equals(node)).findFirst().orElse(null);
        if(target==null) return;
        var roles=child(child(child(draft,"doors"),door.id()),"roles");
        clearRows(); textRow(target.name());
        for(var role:List.of(Role.LEAF,Role.BUTTON,Role.LINKAGE)) {
            row(roleName(role),() -> {roles.putString(node,role.name());refresh();});
        }
        row("返回",this::refresh); finishList();
    }

    private void soundPage(Door door) {
        BuilderDoorSounds.draw(this, draft, doors, door, sources.get(door.id()));
    }

    static CompoundTag child(CompoundTag parent,String key) {
        if (!parent.contains(key, Tag.TAG_COMPOUND)) parent.put(key,new CompoundTag());
        return parent.getCompound(key);
    }

    static String on(boolean value) { return value ? "开" : "关"; }
    private static String roleName(Role r) {return switch(r) {case LEAF->"门扇";case BUTTON->"按钮";case LINKAGE->"仅随动";case CANDIDATE->"待确认";};}
    void scrollToTop() {scroll.setContentOffset(com.apple.library.coregraphics.CGPoint.ZERO);}
    void clearRows() {controls.forEach(UIView::removeFromSuperview);controls.clear();top=0;scrollToTop();}
    private int footerHeight() { return status.isHidden() ? 22 : 39; }

    public CGSize preferredPageSize() {
        return new CGSize(bounds().width, Math.min(235,40+top+footerHeight()));
    }

    public void layoutRows(float h) {
        int footer=footerHeight();
        setBounds(new CGRect(0,0,bounds().width,h));
        scroll.setFrame(new CGRect(4,38,bounds().width-8,Math.max(0,h-38-footer)));
        scroll.setContentSize(new CGSize(scroll.bounds().width,top+2));
        status.setFrame(new CGRect(5,h-38,bounds().width-10,14));
        saveButton.setFrame(new CGRect(5,h-19,textWidth("保存"),15));
        cancelButton.setFrame(new CGRect(8+textWidth("保存"),h-19,textWidth("取消"),15));
    }
    void finishList() {
        if (builder!=null) builder.layoutDoorPanel();
        else {
            layoutRows(preferredPageSize().height);
            if (superview()!=null) superview().setNeedsLayout();
        }
    }
    void redraw() { refresh(); }
    Skin sourceFor(String id) {return sources.get(id);}
    void message(String s) {
        status.setText(new NSString(s)); status.setTooltip(s); status.setHidden(s.isEmpty());
        finishList();
    }
    static float textWidth(String s) {return Minecraft.getInstance().font.width(s)+12;}
    void row(String s,Runnable run) {
        float w=Math.min(textWidth(s),scroll.bounds().width-4);
        var b=button(s,new CGRect(1,top,w,15),run);
        if(s.endsWith("门扇")) b.setTitleColor(UIColor.of(0xff9cd8c0),UIControl.State.ALL);
        else if(s.endsWith("按钮")) b.setTitleColor(UIColor.of(0xffa5cdf5),UIControl.State.ALL);
        else if(s.endsWith("仅随动")) b.setTitleColor(UIColor.of(0xffcabbe1),UIControl.State.ALL);
        addRow(b);
        top += 17;
    }
    void textRow(String s) {
        addRow(label(s,new CGRect(2,top,scroll.bounds().width-4,14)));
        top += 14;
    }
    void field(String name,String text, Consumer<String> apply) {
        float w=scroll.bounds().width;
        textRow(name);
        var input=new UITextField(new CGRect(2,top,Math.min(w-46,Math.max(42,textWidth(text)+24)),15));
        input.setBordered(true);
        input.setMaxLength(80);
        input.setText(text);
        addRow(input);
        addRow(button("应用",new CGRect(input.frame().x+input.frame().width+3,top,textWidth("应用"),15),()->{
            try {apply.accept(input.text()); message(""); refresh();}
            catch(RuntimeException ex) {message(ex instanceof NumberFormatException ? "请输入有效数字" : ex.getMessage());}
        }));
        top+=17;
    }
    private void addRow(UIView view) {controls.add(view);scroll.addSubview(view);}
    public static UILabel label(String text,CGRect frame) {
        var l=new UILabel(frame);l.setText(new NSString(text));l.setTextColor(UIColor.WHITE);return l;
    }
    public static UIButton button(String text,CGRect frame,Runnable run) {
        var b=new UIButton(frame);
        var font=Minecraft.getInstance().font;
        var display=font.width(text)>frame.width-6 ? font.plainSubstrByWidth(text,Math.max(1,(int)frame.width-6-font.width("…")))+"…" : text;
        b.setTitle(new NSString(display), UIControl.State.ALL);
        if (!display.equals(text)) b.setTooltip(text);
        b.setTitleColor(UIColor.WHITE, UIControl.State.ALL);
        b.setBackgroundColor(UIColor.of(0xff393939));
        b.setTitleColor(UIColor.of(0xffffe393),UIControl.State.HIGHLIGHTED);
        b.addTarget(b,UIControl.Event.MOUSE_LEFT_DOWN,(self,sender)->run.run());
        return b;
    }
}
