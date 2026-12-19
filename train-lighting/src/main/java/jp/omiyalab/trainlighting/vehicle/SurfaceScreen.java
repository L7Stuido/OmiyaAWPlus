package jp.omiyalab.trainlighting.vehicle;

import java.util.Properties;
import moe.plushie.armourers_workshop.core.skin.door.IntegratedDoorSample;
import java.nio.file.Files;
import java.nio.file.Path;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.network.PacketDistributor;

final class SurfaceScreen extends Screen {
    private static final Path FILE=FMLPaths.CONFIGDIR.get().resolve("omiya-surfaces.properties");
    private static final String[] LABEL={"车体表面","粉笔字迹","积雪","积灰","湿润与反光","普通蓝图携带字迹","车包携带字迹","资源库样本携带字迹","资源库样本携带雪灰湿润"};
    private static final String[] KEY={"enabled","chalk","snow","dust","wet","blueprintChalk","packChalk","sampleChalk","sampleWeather"};
    static final boolean[] enabled={true,true,true,true,true,true,true,true,false};
    private boolean exporting;
    static int distance=64;
    private final Screen parent;
    private final boolean settings,cloth;
    private float hue,saturation,value;
    private int size,opacity;
    private boolean grain;
    private int drag;

    static void load() {
        if (!Files.exists(FILE)) return;
        var props=new Properties();
        try (var in=Files.newInputStream(FILE)) {
            props.load(in);
            for (int i=0;i<KEY.length;i++) enabled[i]=Boolean.parseBoolean(props.getProperty(KEY[i],i==8?"false":"true"));
            applyExport();
            distance=Math.clamp(Integer.parseInt(props.getProperty("distance","64")),8,256);
        } catch (Exception e) { com.mojang.logging.LogUtils.getLogger().warn("Reading surface options",e); }
    }

    private static void applyExport() {
        SurfaceExport.blueprint=enabled[5];
        SurfaceExport.pack=enabled[6];
        IntegratedDoorSample.saveChalk=enabled[7];
        IntegratedDoorSample.saveWeather=enabled[8];
    }

    private static void save() {
        applyExport();
        var props=new Properties();
        for (int i=0;i<KEY.length;i++) props.setProperty(KEY[i],Boolean.toString(enabled[i]));
        props.setProperty("distance",Integer.toString(distance));
        try (var out=Files.newOutputStream(FILE)) { props.store(out,"OmiyaAWPlus"); }
        catch (Exception e) { com.mojang.logging.LogUtils.getLogger().warn("Saving surface options",e); }
    }

    SurfaceScreen(Screen parent,ItemStack stack) {
        super(Component.literal(parent!=null ? "车体表面显示" : stack.is(SurfaceTools.CLOTH.get()) ? "抹布设置" : "粉笔设置"));
        this.parent=parent;
        settings=parent!=null;
        cloth=stack.is(SurfaceTools.CLOTH.get());
        var brush=SurfaceTools.Brush.current(stack);
        int rgb=brush.color();
        float[] hsv=java.awt.Color.RGBtoHSB((rgb>>16)&255,(rgb>>8)&255,rgb&255,null);
        hue=hsv[0]; saturation=hsv[1]; value=hsv[2];
        opacity=rgb>>>24;
        size=Math.abs(brush.width());
        grain=brush.width()>0;
    }

    private void slider(int y,String label,String unit,int min,int max,int start,java.util.function.IntConsumer set) {
        var slider=new AbstractSliderButton(width/2-96,y,192,18,Component.empty(),(start-min)/(double)(max-min)) {
            int amount() { return min+(int)Math.round(value*(max-min)); }
            protected void updateMessage() { setMessage(Component.literal(label+" "+amount()+unit)); }
            protected void applyValue() { set.accept(amount()); }
        };
        slider.updateMessage();
        addRenderableWidget(slider);
    }

    protected void init() {
        int x=width/2-96, y=height/2-88;
        if (settings) {
            for (int i=exporting?5:0;i<(exporting?LABEL.length:5);i++) {
                int index=i;
                addRenderableWidget(Button.builder(toggle(i),b->{
                    enabled[index]=!enabled[index];
                    b.setMessage(toggle(index));
                }).bounds(x,y+12+(i%5)*18,192,17).build());
            }
            addRenderableWidget(Button.builder(Component.literal(exporting?"显示设置":"保存选项…"),b->{
                exporting=!exporting;
                rebuildWidgets();
            }).bounds(x,y+143,94,17).build());
            if (!exporting) {
                slider(y+103,"显示距离"," 格",8,256,distance,n->distance=n);
                addRenderableWidget(Button.builder(Component.literal("低配 · 仅字迹"),b->preset(false)).bounds(x,y+123,94,19).build());
                addRenderableWidget(Button.builder(Component.literal("恢复默认"),b->preset(true)).bounds(x+98,y+123,94,19).build());
            }
        } else {
            slider(y+(cloth?80:104),"直径"," mm",5,200,size,n->size=n);
            if (!cloth) {
                slider(y+123,"不透明度","%",1,100,Math.round(opacity/2.55f),n->opacity=Math.round(n*2.55f));
                addRenderableWidget(Button.builder(style(),b->{grain=!grain;b.setMessage(style());}).bounds(x,y+142,192,16).build());
            }
        }
        addRenderableWidget(Button.builder(Component.literal("完成"),b->{
            if (!settings) PacketDistributor.sendToServer(new SurfaceTools.Use(BlockPos.ZERO,true,rgb()|(opacity<<24),grain?size:-size));
            onClose();
        }).bounds(x+(settings?98:0),y+(settings?143:cloth?108:160),settings?94:192,16).build());
    }

    private void preset(boolean full) {
        for (int i=0;i<5;i++) enabled[i]=full || i<2;
        distance=full?64:24;
        rebuildWidgets();
    }

    private Component toggle(int i) { return Component.literal(LABEL[i]+(enabled[i]?"  §a开":"  §7关")); }
    private Component style() { return Component.literal(grain?"笔触  粉笔":"笔触  实色"); }
    private int rgb() { return java.awt.Color.HSBtoRGB(hue,saturation,value)&0xffffff; }

    public void onClose() {
        if (settings) {
            save();
            SurfaceClient.settingsChanged();
        }
        minecraft.setScreen(parent);
    }

    public void render(GuiGraphics g,int mx,int my,float partial) {
        super.render(g,mx,my,partial);
        int x=width/2-96,y=height/2-88;
        g.drawCenteredString(font,exporting?Component.literal("车体表面保存选项"):title,width/2,y+(cloth?60:0),0xffffffff);
        if (settings || cloth) return;
        y+=12;
        for (int j=0;j<88;j+=2) {
            g.fill(x+162,y+j,x+176,y+j+2,java.awt.Color.HSBtoRGB(j/87f,1,1));
            for (int i=0;i<156;i+=2)
                g.fill(x+i,y+j,x+i+2,y+j+2,java.awt.Color.HSBtoRGB(hue,i/155f,1-j/87f));
        }
        g.fill(x+180,y,x+192,y+88,0xff000000|rgb());
        g.renderOutline(x+Math.round(saturation*155)-2,y+Math.round((1-value)*87)-2,5,5,0xffffffff);
        g.renderOutline(x+161,y+Math.round(hue*87)-1,16,3,0xffffffff);
    }

    public boolean mouseClicked(double mx,double my,int button) {
        if (!settings && !cloth && button==0) {
            double x=mx-width/2+96,y=my-height/2+76;
            if (y>=0 && y<88 && x>=0 && x<176) {
                drag=x<158?1:2;
                return mouseDragged(mx,my,button,0,0);
            }
        }
        return super.mouseClicked(mx,my,button);
    }

    public boolean mouseDragged(double mx,double my,int button,double dx,double dy) {
        float y=(float)Math.clamp((my-height/2+76)/87,0,1);
        if (drag==2) hue=y;
        else if (drag==1) {
            saturation=(float)Math.clamp((mx-width/2+96)/155,0,1);
            value=1-y;
        } else return super.mouseDragged(mx,my,button,dx,dy);
        return true;
    }

    public boolean mouseReleased(double x,double y,int button) {
        drag=0;
        return super.mouseReleased(x,y,button);
    }
}
