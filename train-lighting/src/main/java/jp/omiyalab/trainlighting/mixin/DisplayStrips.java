package jp.omiyalab.trainlighting.mixin;

import java.util.List;
import java.util.Map;
import com.shanhaii.dashpanels.reverser.content.electronic.DisplayTextureManager;
import net.minecraft.resources.ResourceLocation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(value=DisplayTextureManager.class,remap=false)
public interface DisplayStrips {
    @Accessor("STRIP_TEXTURES") static Map<String,ResourceLocation> textures() { throw new AssertionError(); }
    @Invoker("stripKey") static String key(List<String> urls,int width,int height,boolean vertical) { throw new AssertionError(); }
    @Invoker("requestStrip") static void request(List<String> urls,int width,int height,boolean vertical,String key) { throw new AssertionError(); }
}
