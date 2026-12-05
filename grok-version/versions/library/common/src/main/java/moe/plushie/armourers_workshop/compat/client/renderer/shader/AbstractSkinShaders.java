package moe.plushie.armourers_workshop.compat.client.renderer.shader;

import moe.plushie.armourers_workshop.api.annotation.Available;
import moe.plushie.armourers_workshop.api.annotation.Dist;
import moe.plushie.armourers_workshop.api.annotation.OnlyIn;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;

@Available("[18, 26)")
@OnlyIn(Dist.CLIENT)
public class AbstractSkinShaders {

    private static ShaderInstance INSTANCE;

    public static ResourceLocation location() {
        return ResourceLocation.fromNamespaceAndPath("armourers_workshop", "rendertype_aw_skin");
    }

    public static void set(ShaderInstance shader) {
        INSTANCE = shader;
    }

    public static ShaderInstance get() {
        return INSTANCE;
    }
}
