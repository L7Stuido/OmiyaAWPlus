package jp.omiyalab.trainlighting;

import com.shanhaii.dashpanels.reverser.content.electronic.DisplayTextureManager;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import com.shanhaii.dashpanels.reverser.content.ElectronicDisplayModule;
import jp.omiyalab.trainlighting.mixin.DisplayStrips;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

final class DisplayEmission {
    private record Strip(List<String> urls, int width, int height, boolean vertical) {}
    private static final class State {
        Strip strip;
        String key;
        NativeImage sampled;
        int step = -1;
        long lastValid;
        final int[] colors = new int[4];
    }
    private static final Map<ElectronicDisplayModule,State> states = new WeakHashMap<>();
    private static final int[] DARK = new int[4];
    private static final Class<?> DISPLAY = com.shanhaii.dashpanels.reverser.content.ElectronicDisplayModule.class;
    private static final java.lang.reflect.Method URLS;
    private static final java.lang.reflect.Field POSITION, TICKS, DURATION, START, END;
    static {
        try {
            URLS = DISPLAY.getDeclaredMethod("urls"); URLS.setAccessible(true);
            POSITION = member("renderPosition"); TICKS = member("transitionTicks");
            DURATION = member("animationDuration"); START = member("animationStartPosition");
            END = member("animationTargetFrame");
        } catch (ReflectiveOperationException ex) { throw new ExceptionInInitializerError(ex); }
    }
    private static java.lang.reflect.Field member(String name) throws NoSuchFieldException {
        var field=DISPLAY.getDeclaredField(name); field.setAccessible(true); return field;
    }
    @SuppressWarnings("unchecked")
    static int[] colors(ElectronicDisplayModule screen, float partial) {
        try {
            var urls=(java.util.List<String>)URLS.invoke(screen);
            if(urls.isEmpty()) return DARK;
            float pos=POSITION.getFloat(screen);
            int tick=TICKS.getInt(screen);
            if(tick>=0) {
                float t=Math.clamp((tick+partial)/Math.max(1,DURATION.getInt(screen)),0f,1f);
                float start=START.getFloat(screen);
                pos=start+(END.getInt(screen)-start)*t*t*(3-2*t);
            }
            pos=Math.clamp(pos,0f,urls.size()-1);
            boolean vertical = screen.slideDirectionConfig().get() == ElectronicDisplayModule.SlideDirection.VERTICAL;
            int width = Math.max(1,(int)Math.round(screen.widthConfig().get()*16));
            int height = Math.max(1,(int)Math.round(screen.heightConfig().get()*16));
            var state = states.computeIfAbsent(screen, ignored -> new State());
            var strip = new Strip(urls,width,height,vertical);
            if (!strip.equals(state.strip)) {
                state.strip = new Strip(List.copyOf(urls),width,height,vertical);
                state.key = DisplayStrips.key(urls,width,height,vertical);
                state.sampled = null;
                state.step = -1;
            }
            var texture = DisplayStrips.textures().get(state.key);
            int frames = urls.size();
            if (texture == null) {
                DisplayStrips.request(urls,width,height,vertical,state.key);
                texture = DisplayTextureManager.textureFor(urls.get(Math.round(pos)));
                pos = 0;
                frames = 1;
            }
            var client=Minecraft.getInstance();
            long now=client.level.getGameTime();
            NativeImage image=null;
            if (texture!=null && !texture.equals(DisplayTextureManager.missingTexture())
                    && client.getTextureManager().getTexture(texture) instanceof DynamicTexture tex)
                image=tex.getPixels();
            if (image==null) return state.step>=0 && now-state.lastValid<=5 ? state.colors : DARK;
            state.lastValid=now;
            int step = Math.round(pos*64);
            if (state.sampled != image || state.step != step) {
                for (int i=0; i<4; i++)
                    state.colors[i] = quadrant(image,step/64f,frames,vertical,i);
                state.sampled = image;
                state.step = step;
            }
            return state.colors;
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException("Cannot read display playback",ex);
        }
    }

    private static int quadrant(NativeImage image,float frame,int count,boolean vertical,int quadrant) {
        double r=0,g=0,b=0;
        for (int y=0; y<16; y++) for (int x=0; x<16; x++) {
            double u=((quadrant&1)+(x+.5)/16)*.5;
            double v=((quadrant>>1)+(y+.5)/16)*.5;
            if (vertical) v=(frame+v)/count;
            else u=(frame+u)/count;
            int c=image.getPixelRGBA(Math.min((int)(u*image.getWidth()),image.getWidth()-1),
                    Math.min((int)(v*image.getHeight()),image.getHeight()-1));
            double alpha=(c>>>24)/255.;
            r+=alpha*CabinField.linear(c);
            g+=alpha*CabinField.linear(c>>8);
            b+=alpha*CabinField.linear(c>>16);
        }
        return srgb(r/256)<<16 | srgb(g/256)<<8 | srgb(b/256);
    }
    private static int srgb(double v) {
        return (int)Math.round(255*(v<=.0031308 ? 12.92*v : 1.055*Math.pow(v,1/2.4)-.055));
    }
}
