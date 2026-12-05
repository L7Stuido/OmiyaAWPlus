package moe.plushie.armourers_workshop.builder.client.gui.advancedbuilder.panel;

import com.apple.library.coregraphics.CGRect;
import com.apple.library.coregraphics.CGPoint;
import com.apple.library.uikit.*;
import moe.plushie.armourers_workshop.builder.client.gui.advancedbuilder.document.DocumentEditor;
import moe.plushie.armourers_workshop.core.client.animation.AnimationManager;
import moe.plushie.armourers_workshop.core.client.animation.bind.ClientExecutionContextImpl;
import moe.plushie.armourers_workshop.core.client.bake.BakedSkin;
import moe.plushie.armourers_workshop.core.client.bake.SkinBakery;
import moe.plushie.armourers_workshop.core.client.other.EntitySlot;
import moe.plushie.armourers_workshop.core.client.render.state.SkinRenderState;
import moe.plushie.armourers_workshop.core.client.gui.widget.BaseDialog;
import moe.plushie.armourers_workshop.core.data.ticket.TicketHolder;
import moe.plushie.armourers_workshop.api.client.IGraphicsContext;
import moe.plushie.armourers_workshop.core.client.bake.BakedArmature;
import moe.plushie.armourers_workshop.core.client.bake.BakedSkinPart;
import moe.plushie.armourers_workshop.core.client.render.element.ShapeElement;
import moe.plushie.armourers_workshop.core.math.OpenPoseStack;
import moe.plushie.armourers_workshop.core.math.OpenVector3f;
import moe.plushie.armourers_workshop.core.skin.*;
import moe.plushie.armourers_workshop.core.skin.door.IntegratedDoorCatalog.Door;
import moe.plushie.armourers_workshop.core.skin.door.IntegratedDoorCatalog.Role;
import moe.plushie.armourers_workshop.core.skin.part.SkinPart;
import moe.plushie.armourers_workshop.core.skin.animation.SkinAnimation;
import moe.plushie.armourers_workshop.core.skin.animation.core.SkinAnimationPose;
import moe.plushie.armourers_workshop.core.skin.animation.core.SkinAnimationTransform;
import moe.plushie.armourers_workshop.core.skin.serializer.document.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.phys.AABB;
import java.util.*;

/** Short-lived editor playback scoped to one document. Slice skins borrow the source clip only for preview. */
public final class BuilderDoorPreview {
    private static BuilderDoorPreview current;
    private final DocumentEditor editor;
    private final AdvancedCameraPanel camera;
    private final TicketHolder tickets = new TicketHolder("integrated-door-preview");
    private final Map<SkinDocumentNode,String> instances = new IdentityHashMap<>();
    private final Map<SkinDocumentNode,Map<String,SkinPart>> sourceNodes = new IdentityHashMap<>();
    private final Map<String,Role> roles = new LinkedHashMap<>();
    private BuilderDoorSurfaces surfaces;
    private record Bone(SkinAnimationTransform model, SkinAnimationTransform overlay, SkinAnimationPose pose) {}
    private final Map<SkinDocumentNode,BakedSkin> bound = new IdentityHashMap<>();
    private Playback player;
    private Door door;
    private Skin source;
    private boolean highlightSolids;
    private boolean wantsOpen;
    private double from;
    private long started;
    private int ticks;

    private final class Playback extends AnimationManager {
        private final ClientExecutionContextImpl context;
        private SkinAnimation clip;
        private final Map<SkinDocumentNode,List<Bone>> bones = new IdentityHashMap<>();
        private List<Bone> selected = List.of();

        Playback() {
            super(editor.blockEntity());
            context = new ClientExecutionContextImpl(editor.blockEntity());
        }

        @Override public void process(BakedSkin skin, double seconds, float partialTick) {
            if (clip == null) return;
            for (var bone : selected) bone.model.clear();
            if (clip.isRequiresVirtualMachine()) context.upload(skin.id(), 0, seconds, seconds, partialTick);
            int time = SkinAnimation.toTime(seconds);
            for (var track : clip.animators()) {
                if (track.channel().isBone()) track.process(time, context);
            }
            for (var bone : selected) {
                bone.model.export(bone.pose);
                bone.model.set(bone.pose);
                bone.overlay.set(bone.pose);
            }
        }
    }

    BuilderDoorPreview(DocumentEditor editor,AdvancedCameraPanel camera) {
        this.editor=editor;
        this.camera=camera;
    }

    void show(BuilderDoorPanel parent,Skin source,Door door,CompoundTag config) {
        if (current != null) current.close();
        current=this; this.door=door;this.source=source;
        ticks=config.contains("durationTicks") ? Math.clamp(config.getInt("durationTicks"),1,1200) : door.durationTicks();
        player=new Playback();
        surfaces=new BuilderDoorSurfaces();
        for(var n: door.nodes()) {
            var choice=config.getCompound("roles").getString(n.id());
            Role role=n.role();
            if(!choice.isEmpty()) try {role=Role.valueOf(choice);} catch (IllegalArgumentException ignored) {}
            roles.put(n.id(),role);
        }
        inspect(editor.document().root(),new OpenPoseStack(),BakedArmature.defaultBy(editor.document().type().skinType()));
        var nodeBoxes=surfaces.bounds();
        AABB box=null;
        for(var n:door.nodes()) {
            if(roles.get(n.id()) != Role.LEAF && roles.get(n.id()) != Role.CANDIDATE) continue;
            var partBox=nodeBoxes.get(n.id());
            if(partBox!=null) box=box==null?partBox:box.minmax(partBox);
        }
        if(box==null) {close();parent.message("此门缺少可定位的模型表面");return;}
        focus(box);
        wantsOpen=false; from=0; started=System.nanoTime();
        parent.setHidden(true);
        new Controls(this,parent).showInView(parent, () -> { parent.setHidden(false); close(); });
    }

    private void focus(AABB box) {
        var center=box.getCenter();
        float outwardX=0, outwardZ=0;
        if (box.getXsize() <= box.getZsize()) outwardX=center.x>0?-1:1;
        else outwardZ=center.z>=0?1:-1;
        camera.focusDoor(new OpenVector3f((float)center.x,(float)center.y,(float)center.z),outwardX,outwardZ,
                (float)Math.max(box.getYsize(),Math.max(box.getXsize(),box.getZsize())));
    }

    private void inspect(SkinDocumentNode node,OpenPoseStack pose,BakedArmature armature) {
        if (!node.isEnabled()) return;
        pose.pushPose();
        if (armature!=null && node.isLocked()) {
            var joint=armature.transformByType(node.type());
            if(joint!=null) joint.apply(pose);
        }
        node.transform().apply(pose);
        var skin=SkinLoader.getInstance().getSkin(node.skin().identifier());
        if(skin!=null) {
            surfaces.add(skin.parts(),pose.last().pose().copy(),roles.keySet());
            var originals = new HashMap<String,SkinPart>();
            collectNodes(skin.parts(),originals);
            if (!Collections.disjoint(originals.keySet(),roles.keySet())) sourceNodes.put(node,originals);
        }
        for(var child:node.children()) inspect(child,pose,armature);
        pose.popPose();
    }

    private static void collectNodes(List<SkinPart> parts, Map<String,SkinPart> originals) {
        for (var part : parts) {
            if (part.properties().get("omiya:blockbench_node") instanceof String id) originals.put(id,part);
            collectNodes(part.children(),originals);
        }
    }

    static final class Controls extends BaseDialog {
        private final BuilderDoorPreview preview;
        private final BuilderDoorPanel parent;
        Controls(BuilderDoorPreview preview,BuilderDoorPanel parent) {
            super(new CGRect(0,0, Math.min(Math.max(controlsWidth(),BuilderDoorPanel.textWidth(preview.door.name()+" · 点选模型表面可改绑定")),UIScreen.bounds().width-8), 39));
            this.preview=preview;this.parent=parent;
            setContents(null);
            setBackgroundColor(UIColor.of(0xff1d1d1d));
            titleLabel.setTextColor(UIColor.of(0xfff3deb1));
            titleLabel.setText(new com.apple.library.foundation.NSString(preview.door.name()+" · 点选模型表面可改绑定"));
            titleLabel.setFrame(new CGRect(2,3,bounds().width-4,12));
            String[] labels={"上一扇","试开","试关","下一扇","高亮预览","返回"};
            Runnable[] actions={()->adjacent(-1),()->preview.command(true),()->preview.command(false),()->adjacent(1),()->preview.highlightSolids=!preview.highlightSolids,this::dismiss};
            float x=4;
            for(int i=0;i<labels.length;i++){
                float w=BuilderDoorPanel.textWidth(labels[i]);
                var control=BuilderDoorPanel.button(labels[i],new CGRect(x,19,w,15),actions[i]);
                if (labels[i].equals("高亮预览")) {
                    control.setEnabled(preview.surfaces.hasMarked());
                    control.setTooltip("用黄色斜纹显示此门标记为实体的部分");
                    Runnable tint=()->control.setBackgroundColor(UIColor.of(preview.highlightSolids?0xff8b6a20:0xff393939));
                    tint.run();
                    control.addTarget(control,UIControl.Event.MOUSE_LEFT_DOWN,(self,sender)->tint.run());
                }
                addSubview(control);
                x+=w+3;
            }
        }
        private static float controlsWidth() {
            float width=8;
            for(String label:List.of("上一扇","试开","试关","下一扇","高亮预览","返回")) width+=BuilderDoorPanel.textWidth(label)+3;
            return width;
        }

        private void adjacent(int delta) {
            dismiss(); parent.adjacentPreview(delta);
        }
        @Override protected UIPopoverView makePopoverView() {
            var result=new UIPopoverView(){
                @Override public void layoutSubviews(){
                    super.layoutSubviews();
                    contentView().setCenter(new CGPoint(bounds().width/2,bounds().height-contentView().bounds().height/2-3));
                }
                @Override public void mouseDown(UIEvent event) {
                    if (event.type()!=UIEvent.Type.MOUSE_LEFT_DOWN || contentView().frame().contains(event.locationInWindow()))return;
                    var hit=preview.surfaces.pick(preview.camera.doorRay(event.locationInWindow()));
                    if(hit!=null) {
                        var targetDoor=preview.door;
                        Controls.this.dismiss();
                        parent.editPreviewNode(targetDoor,hit.node());
                    }
                }
                @Override public void keyDown(UIEvent event) {
                    if(event.key().is(org.lwjgl.glfw.GLFW.GLFW_KEY_ESCAPE))Controls.this.dismiss();
                    else super.keyDown(event);
                }
            };
            result.setBackgroundColor(UIColor.of(0));
            result.setContentView(this);
            return result;
        }
    }

    private void command(boolean open) {
        if (open==wantsOpen)return;
        from=progress(); started=System.nanoTime();wantsOpen=open;
    }
    private double progress() {
        double change=(System.nanoTime()-started)/50_000_000.0/ticks;
        return wantsOpen ? Math.min(1,from+change) : Math.max(0,from-change);
    }

    public static void apply(SkinDocumentNode node,SkinRenderState state) {
        var preview=current;
        if(preview==null || state.slots().isEmpty() || !preview.sourceNodes.containsKey(node))return;
        preview.applyModel(node,state);
    }

    private void applyModel(SkinDocumentNode node,SkinRenderState state) {
        var slot=state.slots().getFirst();
        var baked=slot.skin();
        if(baked.animations().isEmpty()) {
            String id=instances.computeIfAbsent(node,n-> {
                var slice=slot.skin().skin();
                var animated=new Skin.Builder(slice.type()).parts(slice.parts()).animations(source.animations())
                        .properties(slice.properties()).settings(slice.settings()).paintData(slice.paintData())
                        .version(slice.fileVersion()).build();
                String key="db:door-preview-"+UUID.randomUUID();
                SkinLoader.getInstance().addSkin(key,animated);
                return key;
            });
            baked=SkinBakery.getInstance().loadSkin(tickets.get(id));
            if(baked==null) return;
            var newSlot=new EntitySlot(baked,slot.paintScheme(),slot.itemStack(),slot.descriptor());
            state.prepare(List.of(newSlot));
        }
        if (bound.put(node,baked) != baked) {
            var bones = new ArrayList<Bone>();
            bindPoses(baked.parts(),sourceNodes.get(node),bones);
            player.bones.put(node,bones);
        }
        String clip=!wantsOpen && !door.closeClip().isEmpty()?door.closeClip():door.openClip();
        player.selected=player.bones.get(node);
        player.clip=baked.animations().stream().filter(a->a.name().equals(clip)).findFirst().orElse(null);
        double p=progress();
        if(!wantsOpen && !door.closeClip().isEmpty()) p=1-p;
        state.setAnimationManager(player);
        state.setAnimationTick(player.clip == null ? 0 : p*player.clip.duration());
    }

    private void bindPoses(List<BakedSkinPart> parts, Map<String,SkinPart> originals, List<Bone> bones) {
        for (var part : parts) {
            var original = originals.get(part.part().properties().get("omiya:blockbench_node"));
            if (original != null) {
                for (var child : part.transform().children()) {
                    if (child instanceof SkinAnimationTransform model) {
                        // A second render of this baked skin may reset it before the overlay is drawn.
                        var overlay = new SkinAnimationTransform(model.parent());
                        bones.add(new Bone(model,overlay,new SkinAnimationPose()));
                        surfaces.pose(original,overlay);
                    }
                }
            }
            bindPoses(part.children(),originals,bones);
        }
    }

    public static void drawSelection(SkinDocument document,IGraphicsContext context) {
        var preview=current;
        if(preview==null || preview.editor.document()!=document) return;
        if (preview.highlightSolids) preview.surfaces.drawMarked(context::draw);
        var boxes=preview.surfaces.bounds();
        boxes.forEach((id,box)->{
            var role=preview.roles.get(id);
            if(role==Role.LINKAGE)return;
            int color=role==Role.BUTTON?0xff71cfff:role==Role.CANDIDATE?0xffffb342:0xff82ea86;
            context.draw(ShapeElement.stroke(box.inflate(.075),color));
        });
    }

    public void close() {
        if(current!=this)return;
        current=null;
        highlightSolids=false;
        camera.restoreDoorFocus();
        player=null;
        tickets.invalidate();
        instances.values().forEach(id->SkinLoader.getInstance().removeSkin(id));
        instances.clear();sourceNodes.clear();roles.clear();bound.clear();surfaces=null;
    }

    public static void onEditorClose(SkinDocument document) {
        if(current!=null && current.editor.document()==document) current.close();
    }
}
