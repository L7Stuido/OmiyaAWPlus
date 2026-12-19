package jp.omiyalab.trainlighting.assembly;

import com.apple.library.coregraphics.CGPoint;
import com.apple.library.coregraphics.CGRect;
import com.apple.library.coregraphics.CGSize;
import com.apple.library.foundation.NSString;
import com.apple.library.uikit.*;
import com.crystaelix.simurail.addon.client.bbmodel.BbModelLibrary;
import com.crystaelix.simurail.addon.client.bbmodel.CeePantographSkin;
import jp.omiyalab.trainlighting.assembly.CarLayout.*;
import moe.plushie.armourers_workshop.builder.client.gui.advancedbuilder.document.DocumentEditor;
import moe.plushie.armourers_workshop.builder.client.gui.advancedbuilder.panel.AdvancedRightCardPanel;
import moe.plushie.armourers_workshop.core.skin.Skin;
import moe.plushie.armourers_workshop.core.skin.door.IntegratedDoorCatalog;
import moe.plushie.armourers_workshop.core.skin.property.SkinProperty;
import moe.plushie.armourers_workshop.core.skin.serializer.document.SkinDocumentExporter;
import moe.plushie.armourers_workshop.core.utils.OpenGameProfile;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import org.slf4j.LoggerFactory;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.util.tinyfd.TinyFileDialogs;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.function.Consumer;

import static moe.plushie.armourers_workshop.builder.client.gui.advancedbuilder.panel.BuilderDoorPanel.button;
import static moe.plushie.armourers_workshop.builder.client.gui.advancedbuilder.panel.BuilderDoorPanel.label;

public final class AssemblyPanel extends UIView {
    private static final SkinProperty<String> CONFIG=SkinProperty.normal("omiya:car_assembly","");
    private final DocumentEditor editor;
    private final Runnable close;
    private final UIScrollView list=new UIScrollView(CGRect.ZERO);
    private final UILabel status=label("",CGRect.ZERO);
    private final UIButton export=button("导出为 Sable 蓝图",new CGRect(0,0,116,17),this::export);
    private final UIButton save=button("保存",new CGRect(0,0,40,17),this::save);
    private final List<UIView> rows=new ArrayList<>();
    private final List<UIButton> tabs=new ArrayList<>();
    private CarLayout layout;
    private int y;
    private int page;
    private int doorCount;
    private int seatCount;
    private boolean collision;
    private Part selected;
    private boolean gangwayOnly;

    public static void register() {
        AdvancedRightCardPanel.assemblyFactory=AssemblyPanel::new;
        AdvancedRightCardPanel.vehicleFactory=VehicleProjectPanel::new;
    }

    public AssemblyPanel(DocumentEditor editor,Runnable close) {
        super(new CGRect(0,0,200,240));
        this.editor=editor;
        this.close=close;
        setBackgroundColor(UIColor.of(0xff1d1d1d));
        var header=label("单节装配",new CGRect(7,4,110,16));
        header.setTextColor(UIColor.of(0xffffdf97));
        addSubview(header);
        addSubview(button("返回",new CGRect(153,4,40,15),this::back));
        String[] names={"车体","OSP","DashPanels"};
        for (int i=0;i<names.length;i++) {
            int target=i;
            var tab=button(names[i],new CGRect(6+i*53,24,i==2?82:50,16),()->{
                page=target;
                selected=null;
                gangwayOnly=false;
                refresh();
            });
            tabs.add(tab);
            addSubview(tab);
        }
        addSubview(list);
        addSubview(status);
        save.setBackgroundColor(UIColor.of(0xff454545));
        export.setBackgroundColor(UIColor.of(0xff31624d));
        addSubview(save);
        addSubview(export);
        try {
            var skin=skin();
            doorCount=IntegratedDoorCatalog.from(skin).size();
            var model=jp.omiyalab.trainlighting.vehicle.PlacedDoors.defaultModel(skin);
            if (model!=null) {
                seatCount=model.seatCount();
                collision=model.hasMarkedSolids();
            }
            String data=editor.document().properties().get(CONFIG);
            layout=data==null || data.isBlank()? CarLayout.defaults(skin):CarLayout.parse(data);
            BbModelLibrary.loadConfiguredModels();
            refresh();
        } catch (Exception e) {
            layout=new CarLayout();
            refresh();
            error(e);
        }
    }

    @Override public void layoutSubviews() {
        super.layoutSubviews();
        if (list==null) return;
        float h=bounds().height;
        list.setFrame(new CGRect(4,44,bounds().width-8,Math.max(16,h-87)));
        status.setFrame(new CGRect(6,h-41,bounds().width-12,15));
        save.setFrame(new CGRect(6,h-22,40,17));
        export.setFrame(new CGRect(bounds().width-122,h-22,116,17));
    }

    private Skin skin() throws Exception {
        var player=Minecraft.getInstance().player;
        if (player==null) throw new IllegalStateException("请在世界中打开建造台");
        return new SkinDocumentExporter(editor.document()).execute(player,new OpenGameProfile(player.getUUID(),player.getGameProfile().getName()));
    }

    private void back() {
        if (selected!=null) {selected=null;gangwayOnly=false;refresh();}
        else close.run();
    }

    private void clear() {
        rows.forEach(UIView::removeFromSuperview);
        rows.clear();
        list.setContentOffset(CGPoint.ZERO);
        y=1;
    }

    private void row(UIView view) {
        list.addSubview(view);
        rows.add(view);
    }

    private void text(String text) {
        row(label(text,new CGRect(3,y,185,14)));
        y+=15;
    }

    private void action(String name,Runnable run) {
        row(button(name,new CGRect(2,y,181,16),run));
        y+=18;
    }

    private void input(String caption,String value,Consumer<String> apply) {
        text(caption);
        var field=new UITextField(new CGRect(2,y,142,16));
        field.setBordered(true);
        field.setMaxLength(8192);
        field.setText(value);
        row(field);
        row(button("应用",new CGRect(146,y,37,16),()->{
            try {apply.accept(field.text().strip()); message("已应用",false);refresh();}
            catch (RuntimeException e) {error(e);}
        }));
        y+=19;
    }

    private void end() {list.setContentSize(new CGSize(184,y+3));}

    private void refresh() {
        if (layout==null) return;
        for (int i=0;i<tabs.size();i++) {
            tabs.get(i).setBackgroundColor(UIColor.of(i==page?0xff38624e:0xff393939));
        }
        clear();
        if (selected!=null) {
            details(selected);
        } else if (page==0) {
            input("蓝图名称",layout.name,s->layout.name=s);
            text("时装工坊   "+doorCount+" 个门口   "+seatCount+" 个座位");
            text("自定义碰撞箱   "+(collision?"已载入":"无"));
            action("乘务布局",this::cabins);
            if (layout.cabin != null) {
                var data = layout.cabin;
                if (!layout.driverOnly()) text(data.getAsJsonArray("doors").size()+" 客门    "+data.getAsJsonArray("seats").size()
                        +" 座    "+data.getAsJsonArray("stands").size()+" 站位");
                if (data.has("cab")) text("驾驶室    "+data.getAsJsonObject("cab").get("forward").getAsString());
                if (data.has("rearCab")) text("后驾驶室    "+data.getAsJsonObject("rearCab").get("forward").getAsString());
            }
            action("制动预设", this::brakes);
            text(layout.brake.label);
            if (layout.brake != Brake.NONE && layout.brake != Brake.SMALL)
                text("前后 BP 接头 · 棍木制动风管");
            action("隐藏仪表台底板    "+(layout.transparentPanels?"开":"关"),()->{
                layout.transparentPanels=!layout.transparentPanels;
                refresh();
            });
            for (Kind kind:Kind.values()) {
                long count=layout.parts.stream().filter(p->p.kind==kind).count();
                if (count>0) action(kind.label+"    × "+count,()->{ page=kind.panel()?2:1; refresh(); });
            }
            action("读取本地装配表",this::presets);
            long installed = layout.parts.stream().filter(p -> p.gangway()!=null).count();
            if (installed>0) action("自定义风挡    × "+installed,()->{page=1;refresh();});
        } else {
            action(page==1?"+ 添加 OSP 部件":"+ 灯具 / 行先 / 仪表",this::add);
            if (page==1 && CarLayout.GANGWAYS) {
                for (var hook : layout.parts) {
                    if (hook.kind != Kind.COUPLER) continue;
                    var gangway = hook.gangway();
                    String state = "未安装";
                    if (gangway != null) {
                        String model = gangway.get("model").getAsString();
                        String mode = gangway.get("automatic").getAsBoolean() ? "自动" : "手动";
                        state = mode+"  "+(model.isBlank() ? "默认踏板" : CarLayout.display(model));
                    }
                    String label = (hook.reverse ? "后端风挡" : "前端风挡")+"  "+state;
                    action(label,()->{selected=hook;gangwayOnly=true;refresh();});
                    rows.getLast().setTooltip(label+"  ·  车钩 "+hook.pos().toShortString());
                }
            }
            int index=0;
            for (var p:layout.parts) {
                if (p.kind.panel()!=(page==2)) continue;
                String name=++index+"  "+p.title();
                if (page==1) name+="   "+CarLayout.display(p.model);
                action(name,()->{selected=p;refresh();});
            }
        }
        end();
    }

    private void brakes() {
        clear();
        action("返回车型",this::refresh);
        for (var brake : Brake.values()) action(brake.label, () -> {
            try {
                layout.selectBrake(brake);
                refresh();
                message("已选择 "+brake.label,false);
            } catch (Exception e) { error(e); }
        });
        end();
    }

    private void cabins() {
        clear();
        action("返回车型",this::refresh);
        action("清除乘务布局",()->{layout.cabin=null;refresh();});
        try {
            Files.createDirectories(PassengerCabin.DIRECTORY);
            try (var files=Files.list(PassengerCabin.DIRECTORY)) {
                var layouts = files.filter(Files::isRegularFile)
                        .filter(f->f.getFileName().toString().endsWith(".json")).sorted().toList();
                if (layouts.isEmpty()) {
                    text("请将乘务 JSON 放入");
                    text("config/omiya_assembly/cabins");
                }
                for (var file:layouts) action(file.getFileName().toString(),()->{
                    try {
                        layout.cabin=PassengerCabin.read(file);
                        refresh();
                        message("已载入乘务布局",false);
                    } catch(Exception e){error(e);}
                });
            }
        } catch(Exception e){error(e);}
        end();
    }

    private void presets() {
        clear();
        action("返回车型",this::refresh);
        try {
            Files.createDirectories(CarLayout.DIRECTORY);
            try (var files=Files.list(CarLayout.DIRECTORY)) {
                files.filter(f->f.getFileName().toString().endsWith(".json")).sorted().forEach(f->
                    action(f.getFileName().toString(),()->{
                        try { layout=CarLayout.load(f);refresh();message("已载入装配表",false); }
                        catch(Exception e){error(e);}
                    }));
            }
        } catch(Exception e){error(e);}
        end();
    }

    private void add() {
        clear();
        action("返回列表",this::refresh);
        for (var kind:Kind.values()) if (!kind.brakeControl() && kind.panel()==(page==2)) action(kind.label,()->{
            selected=new Part(kind,kind==Kind.PANTOGRAPH?5:0,kind.panel()?-9:7);
            layout.parts.add(selected);
            refresh();
        });
        end();
    }

    private static String xyz(double x,double y,double z) {
        return String.format(Locale.ROOT,"%.4f %.4f %.4f",x,y,z);
    }

    private static double[] values(String s,int count) {
        var nums=Arrays.stream(s.split("[,，\\s]+")).mapToDouble(Double::parseDouble).toArray();
        if (nums.length!=count || Arrays.stream(nums).anyMatch(n->!Double.isFinite(n))) throw new IllegalArgumentException("请输入 "+count+" 个数");
        return nums;
    }

    private void details(Part p) {
        // OSP appends its editor at the tail of this method. Keep one set of controls.
        if (gangwayOnly) {
            text((p.reverse ? "后端风挡" : "前端风挡")+"  ·  车钩 "+p.pos().toShortString());
            text("安装格占用时自动移位并补偿偏移");
        } else {
            partDetails(p);
        }
    }

    private void partDetails(Part p) {
        text(p.kind.label);
        if (p.kind.panel() && !p.kind.doorControl()) input("元件名（留空自动命名）",p.name,s->p.name=s.strip());
        if (p.kind==Kind.DUAL_SOCKET) input("双口中心距（BB）",Double.toString(p.socketSpacing*16),
                value->p.socketSpacing=Double.parseDouble(value)/16);
        if (p.kind==Kind.DUAL_SOCKET) action(p.openSockets?"端口留空":"预接回环线",()->{
            p.openSockets=!p.openSockets;
            refresh();
        });
        if (p.kind==Kind.INSTRUMENT) action("仪表包  "+p.instrument,()->instruments(p));
        if (!p.kind.panel()) action("模型  "+CarLayout.display(p.model),()->models(p));
        input("方块格  X Y Z",p.x+" "+p.y+" "+p.z,s->{
            var a=values(s,3);
            if (Arrays.stream(a).anyMatch(v->v!=Math.rint(v))) throw new IllegalArgumentException("方块格需要整数");
            p.x=(int)a[0];p.y=(int)a[1];p.z=(int)a[2];
        });
        input("偏移  X Y Z（格）",xyz(p.dx,p.dy,p.dz),s->{var a=values(s,3);p.dx=a[0];p.dy=a[1];p.dz=a[2];});
        action("朝向  "+(p.reverse?"后 / +Z":"前 / -Z"),()->{p.reverse=!p.reverse;refresh();});
        if (p.kind!=Kind.COUPLER) input("旋转  X Y Z（度）",xyz(p.pitch,p.yaw,p.roll),s->{
            var a=values(s,3);p.pitch=a[0];p.yaw=a[1];p.roll=a[2];
        });
        if (p.kind==Kind.BOGEY) {
            input("轴数  轴距（BB）",p.axles+" "+p.spacing,s->{
                var a=values(s,2);
                if (a[0]!=Math.rint(a[0])) throw new IllegalArgumentException("轴数需要整数");
                p.axles=(int)a[0];
                p.spacing=(int)Math.round(a[1]);
            });
            input("轴心偏移（格）",Double.toString(p.axleOffset),s->p.axleOffset=Double.parseDouble(s));
            if (!p.model.isEmpty()) {
                input("转速（%）  每周期圈数",p.animationRate+" "+p.revolutions,s->{
                    var a=values(s,2);
                    if (a[0]!=Math.rint(a[0]) || a[1]!=Math.rint(a[1])) throw new IllegalArgumentException("请填写整数");
                    p.animationRate=(int)a[0];
                    p.revolutions=(int)a[1];
                });
                action("轮转方向  "+(p.invert?"反向":"正向"),()->{p.invert=!p.invert;refresh();});
            }
        }
        if (p.kind==Kind.COUPLER) {
            action("钩型  "+(p.hook.equals("shibata")?"密着钩":"自动钩"),()->{
                p.hook=p.hook.equals("shibata")?"knuckle":"shibata";refresh();
            });
            action("电气连接  "+(p.electric?"开":"关"),()->{p.electric=!p.electric;refresh();});
        }
        if (!p.model.isEmpty() && p.kind!=Kind.PANTOGRAPH) {
            var clips=BbModelLibrary.animationNames(p.model);
            if (!clips.isEmpty()) action("动画  "+(p.animation.isEmpty()?"无":p.animation),()->{
                int index=clips.indexOf(p.animation)+1;
                p.animation=index<clips.size()?clips.get(index):"";
                refresh();
            });
        }
        if (p.kind==Kind.DISPLAY || p.kind==Kind.STRIP) {
            input(p.kind==Kind.DISPLAY?"宽 高（BB）":"长 宽（格）",p.width+" "+p.height,s->{
                var a=values(s,2);p.width=a[0];p.height=a[1];
            });
        } else if (p.kind==Kind.WHITE || p.kind==Kind.RED) input("灯径倍率",Double.toString(p.width),s->p.width=Double.parseDouble(s));
        if (p.kind==Kind.DISPLAY) input("行先图片网址（逗号分隔）",p.images,s->p.images=s);
        if (!p.kind.brakeControl()) action("移除此部件",()->{layout.parts.remove(p);back();});
    }

    private void instruments(Part part) {
        clear();
        action("返回部件",this::refresh);
        try {
            Files.createDirectories(CabInstruments.DIRECTORY);
            for (var root:List.of(CabInstruments.DIRECTORY,CabInstruments.LIBRARY)) {
                if (!Files.isDirectory(root)) continue;
                try (var files=Files.list(root)) {
                    for (var path:files.sorted().toList()) {
                        String key=path.getFileName().toString();
                        if (!Files.isDirectory(path) && !key.endsWith(".zip")) continue;
                        String display=key;
                        if (key.matches("[a-f0-9]{64}")) display=CabInstruments.read(key).definition().name;
                        action(display,()->{
                            try {
                                var pack=CabInstruments.read(key);
                                part.instrument=key;
                                refresh();
                                message(pack.definition().name,false);
                            } catch (Exception e) {error(e);}
                        });
                    }
                }
            }
            if (y<22) text("config/omiya_assembly/instruments");
        } catch (Exception e) {error(e);}
        end();
    }

    private void models(Part p) {
        clear();
        action("导入本地 .bbmodel",()->importModel(p));
        action("原生模型",()->{p.model="";p.animation="";refresh();});
        action("刷新 OSP 模型库",()->{BbModelLibrary.reloadConfiguredModels();models(p);});
        for (String id:BbModelLibrary.getModelIds()) {
            if (p.kind==Kind.PANTOGRAPH && !CeePantographSkin.validationError(id).isEmpty()) continue;
            action(CarLayout.display(id),()->chooseModel(p,id));
            rows.getLast().setTooltip(id);
        }
        end();
    }

    private void importModel(Part p) {
        try (var stack=MemoryStack.stackPush()) {
            var filter=stack.mallocPointer(1);
            filter.put(stack.UTF8("*.bbmodel")).flip();
            var path=TinyFileDialogs.tinyfd_openFileDialog("导入"+p.kind.label,
                    BbModelLibrary.configuredDirectory().toString(),filter,"Blockbench (*.bbmodel)",false);
            if (path==null) return;
            var id=BbModelLibrary.importPersistentFile(Path.of(path));
            if (p.kind==Kind.PANTOGRAPH && !CeePantographSkin.validationError(id).isEmpty())
                throw new IllegalArgumentException("弓模型需要 raise 动画和 contact 组");
            chooseModel(p,id);
        } catch (Exception e) { error(e); }
    }

    private void chooseModel(Part p,String id) {
        p.model=id;
        var animations=BbModelLibrary.animationNames(id);
        p.animation=p.kind==Kind.BOGEY && !animations.isEmpty()?animations.getFirst():"";
        refresh();
    }

    private void commit() {
        if (layout==null) throw new IllegalArgumentException("请重新打开车体");
        layout.fileName();
        layout.parts.forEach(Part::validate);
        layout.validateAudio();
        if (layout.cabin != null && !layout.driverOnly()) PassengerCabin.encode(layout.cabin);
        String json=CarLayout.JSON.toJson(layout);
        if (json.getBytes(java.nio.charset.StandardCharsets.UTF_8).length>60000)
            throw new IllegalArgumentException("装配表过大");
        editor.beginEditing();
        try { editor.document().put(CONFIG,json); }
        finally { editor.endEditing(); }
    }

    private void save() {
        try {commit();message("已保存到建造台",false);}
        catch (Exception e) {error(e);}
    }

    private void export() {
        try {
            commit();
            var result=CarBlueprint.export(skin(),layout);
            boolean large = java.nio.file.Files.size(result)>16L*1024*1024;
            message(large ? "已导出，超出 Sable 1.0.27 工具 16 MiB 限制" : "已导出 "+result.getFileName(),large);
            Minecraft.getInstance().player.displayClientMessage(Component.literal("Sable-Schematics/"+result.getFileName()),false);
        } catch (Exception e) {error(e);}
    }

    private void error(Exception e) {
        LoggerFactory.getLogger(AssemblyPanel.class).warn("Single car assembly",e);
        message(e instanceof NumberFormatException?"数值格式错误":Objects.toString(e.getMessage(),"装配失败"),true);
    }

    private void message(String msg, boolean warning) {
        status.setTextColor(UIColor.of(warning?0xffffb680:0xffa3dfba));
        status.setText(new NSString(Minecraft.getInstance().font.plainSubstrByWidth(msg,183)));
        status.setTooltip(msg);
    }
}
