package jp.omiyalab.trainlighting.assembly;

import com.apple.library.coregraphics.CGRect;
import com.apple.library.foundation.NSString;
import com.apple.library.uikit.*;
import moe.plushie.armourers_workshop.core.client.gui.widget.SkinPreviewView;
import moe.plushie.armourers_workshop.core.skin.SkinDescriptor;
import moe.plushie.armourers_workshop.core.skin.SkinLoader;
import moe.plushie.armourers_workshop.core.skin.SkinTypes;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.util.tinyfd.TinyFileDialogs;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;

import static moe.plushie.armourers_workshop.builder.client.gui.advancedbuilder.panel.BuilderDoorPanel.button;
import static moe.plushie.armourers_workshop.builder.client.gui.advancedbuilder.panel.BuilderDoorPanel.label;

final class VehicleProjectPanel extends UIView {
    private final UILabel title=label("整车工程",new CGRect(7,4,142,16));
    private final UILabel unit=label("",new CGRect(31,48,138,16));
    private final UILabel details=label("",CGRect.ZERO);
    private final UILabel equipment=label("",CGRect.ZERO);
    private final UILabel status=label("选择含 manifest.json 的整车 ZIP",CGRect.ZERO);
    private final UIButton previous=button("<",new CGRect(6,47,21,16),()->select(-1));
    private final UIButton next=button(">",new CGRect(171,47,21,16),()->select(1));
    private final UIButton export=button("导出并发布 Sable 蓝图",new CGRect(6,0,184,18),this::export);
    private final SkinPreviewView preview=new SkinPreviewView(CGRect.ZERO);
    private final UILabel[] summary=new UILabel[6];
    private VehicleProject project;
    private int index;

    VehicleProjectPanel(Runnable close) {
        super(new CGRect(0,0,200,240));
        setBackgroundColor(UIColor.of(0xff1d1d1d));
        title.setTextColor(UIColor.of(0xffffdf97));
        addSubview(title);
        addSubview(button("返回",new CGRect(153,4,40,15),()->{
            preview.removeFromSuperview();
            close.run();
        }));
        addSubview(button("选择整车 ZIP",new CGRect(6,24,186,17),this::choose));
        export.setBackgroundColor(UIColor.of(0xff31624d));
        preview.setBackgroundColor(UIColor.of(0xff29323a));
        for (var view : new UIView[]{unit,previous,next,details,equipment,export}) {
            view.setHidden(true);
            addSubview(view);
        }
        for (int i=0;i<summary.length;i++) {
            summary[i]=label("",new CGRect(7,76+i*18,183,15));
            addSubview(summary[i]);
        }
        addSubview(status);
    }

    @Override public void layoutSubviews() {
        super.layoutSubviews();
        if (preview==null) return;
        float w=bounds().width-12, h=bounds().height;
        if (preview.superview()!=null) resizePreview();
        for (int i=0;i<summary.length;i++) if (summary[i]!=null) summary[i].setHidden(92+i*18>h-83);
        details.setFrame(new CGRect(6,h-81,w,15));
        equipment.setFrame(new CGRect(6,h-65,w,15));
        status.setFrame(new CGRect(6,h-46,w,17));
        export.setFrame(new CGRect(6,h-23,w,18));
    }

    private void resizePreview() {
        var area=preview.superview().bounds();
        preview.setFrame(new CGRect(100,17,Math.max(1,area.width-200),Math.max(1,area.height-17)));
    }

    private void choose() {
        try (var stack=MemoryStack.stackPush()) {
            var filter=stack.mallocPointer(1);
            filter.put(stack.UTF8("*.zip")).flip();
            var path=TinyFileDialogs.tinyfd_openFileDialog("导入整车工程","",filter,"Vehicle ZIP (*.zip)",false);
            if (path!=null) load(Path.of(path));
        } catch (Exception e) { error(e); }
    }

    void load(Path file) throws java.io.IOException {
        var candidate=VehicleProject.open(file);
        show(candidate,0);
        message((project.reused() ? "复用已验证版本" : "已核验全部单元")+" · "+project.manifest().files().size()+" 个文件");
    }

    private void select(int change) {
        try { show(project,Math.floorMod(index+change,project.manifest().units().size())); }
        catch (Exception e) { error(e); }
    }

    private void show(VehicleProject candidate,int number) throws java.io.IOException {
        var manifest=candidate.manifest();
        var entry=manifest.units().get(number);
        var layout=candidate.layout(entry);
        var skin=candidate.skin(entry);
        String key="db:vehicle"+manifest.hash()+"_"+number;
        SkinLoader.getInstance().addSkin(key,skin);
        if (preview.superview()==null) window().addSubview(preview);
        resizePreview();
        preview.setSkin(new SkinDescriptor(key,SkinTypes.BLOCK));
        project=candidate;
        index=number;
        int count=manifest.units().size();
        display(title,manifest.name()+"  "+manifest.revision(),140);
        display(unit,(number+1)+" / "+count+"   "+entry.id(),135);
        display(details,layout.brake.label+"    Z "+entry.z()+(entry.flip()?"  反向":""),184);
        long gauges=layout.parts.stream().filter(p->p.kind==CarLayout.Kind.INSTRUMENT).count();
        long running=layout.parts.stream().filter(p->p.kind==CarLayout.Kind.BOGEY).count();
        long hooks=layout.parts.stream().filter(p->p.kind==CarLayout.Kind.COUPLER).count();
        display(equipment,"转向架 "+running+"   车钩 "+hooks+"   仪表 "+gauges,184);
        var body=jp.omiyalab.trainlighting.vehicle.PlacedDoors.defaultModel(skin);
        long pans=layout.parts.stream().filter(p->p.kind==CarLayout.Kind.PANTOGRAPH).count();
        long sockets=layout.parts.stream().filter(p->p.kind==CarLayout.Kind.DUAL_SOCKET).count();
        display(summary[0],"车体预览    "+entry.id(),183);
        display(summary[1],"座位 "+(body==null?0:body.seatCount())+"   门组 "+(body==null?0:body.groups.size()),183);
        display(summary[2],"受电弓 "+pans+"   重联插座 "+sockets,183);
        display(summary[3],layout.cabin!=null && layout.cabin.has("rearCab") ? "双端驾驶室" :
                layout.cabin!=null && layout.cabin.has("cab") ? "单端驾驶室" : "无驾驶室",183);
        display(summary[4],"共 "+count+" 张单节蓝图",183);
        display(summary[5],"版本 "+manifest.hash().substring(0,12),183);
        previous.setHidden(count<2);
        next.setHidden(count<2);
        for (var view : new UIView[]{unit,preview,details,equipment,export}) view.setHidden(false);
    }

    private void export() {
        var active=project;
        try {
            var paths=active.export(text->{if (project==active) message(text);});
            var player=Minecraft.getInstance().player;
            if (player!=null) player.displayClientMessage(Component.literal("Sable-Schematics/ "+
                    String.join("、",paths.stream().map(p->p.getFileName().toString()).toList())),false);
        } catch (Exception e) { error(e); }
    }

    private void error(Exception error) {
        LoggerFactory.getLogger(VehicleProjectPanel.class).warn("Vehicle ZIP",error);
        status.setTextColor(UIColor.of(0xffffb680));
        display(status,java.util.Objects.toString(error.getMessage(),"导入失败"),184);
    }

    private void message(String text) {
        status.setTextColor(UIColor.of(0xffa3dfba));
        display(status,text,184);
    }

    private static void display(UILabel label,String text,int width) {
        label.setText(new NSString(Minecraft.getInstance().font.plainSubstrByWidth(text,width)));
        label.setTooltip(text);
    }
}
