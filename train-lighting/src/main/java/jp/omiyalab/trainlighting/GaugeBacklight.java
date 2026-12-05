package jp.omiyalab.trainlighting;

import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LightTexture;
import java.util.Set;
import moth.boxxed.panels.util.PreLoadedModel;
import net.irisshaders.iris.Iris;
import net.irisshaders.iris.api.v0.IrisApi;
import net.neoforged.fml.ModList;
import static com.shanhaii.dashpanels.reverser.index.ReverserPreloadedModels.*;

/** Revelation draws the dial's final eyes pass into its material buffer with blending disabled. */
public final class GaugeBacklight {
    private static final boolean HAS_IRIS = ModList.get().isLoaded("iris");
    private static String lastPack;
    private static boolean revelation;
    private static final int NIGHT_FACE_EMISSION = 0xa57250;
    private static final int DAY_FACE_TINT = 0xf4f4f4;

    private static final Set<PreLoadedModel> FACES = Set.of(SPEEDMETER_BASE_GLOW, PRESSURE_BC_BP_GLOW,
            PRESSURE_MR_AUI_GLOW, VA_INDICATOR_GLOW, VV_INDICATOR_GLOW, AA_INDICATOR_GLOW);
    private static final Set<PreLoadedModel> NEEDLES = Set.of(SPEEDMETER_PING, PRESSURE_BC_BP_PING,
            PRESSURE_MR_AUI_PING, VA_INDICATOR_VPING, VA_INDICATOR_APING, VV_INDICATOR_VPING,
            VV_INDICATOR_APING, AA_INDICATOR_VPING, AA_INDICATOR_APING);


    public static boolean active() {
        if (!HAS_IRIS || !IrisApi.getInstance().isShaderPackInUse()) return false;
        String pack = Iris.getCurrentPackName();
        if (!java.util.Objects.equals(pack,lastPack)) {
            lastPack = pack;
            revelation = pack != null && pack.toLowerCase(Locale.ROOT).contains("revelation");
        }
        return revelation;
    }

    public static boolean activeOnSurface() {
        return active() && (!LocalLights.bodyOnlyMode() || BodyDraw.submitting());
    }

    /** Smoothly reduce the dial backlight as daylight increases. */
    private static float daylight() {
        var level = Minecraft.getInstance().level;
        if (level == null) return 0;
        double phase = (level.getDayTime() % 24000L - 6000) * (Math.PI * 2 / 24000);
        double sun = Math.cos(phase);
        double x = Math.clamp((sun + .04) / .36,0,1);
        return (float)(x*x*(3-2*x));
    }

    private static int blend(int a,int b,float amount) {
        int r=Math.round(((a>>16)&255)*(1-amount)+((b>>16)&255)*amount);
        int g=Math.round(((a>>8)&255)*(1-amount)+((b>>8)&255)*amount);
        int blue=Math.round((a&255)*(1-amount)+(b&255)*amount);
        return r<<16|g<<8|blue;
    }

    public static int dialLight() {
        float day = daylight();
        int sky = Math.round(15 * day);
        int block = 4 + Math.round(6 * day);
        return LightTexture.pack(block,sky);
    }

    public static float lampOutput() {
        return 1-daylight();
    }

    /** Match the white dial's tint intensity without giving a coloured lens its warm cast. */
    public static float indicatorTint() {
        int face = blend(NIGHT_FACE_EMISSION, DAY_FACE_TINT, daylight());
        return (.2126f * (face >> 16) + .7152f * ((face >> 8) & 255) + .0722f * (face & 255)) / 255f;
    }

    public static int indicatorColor(int rgb) {
        return blend(0, rgb, indicatorTint());
    }

    public static boolean isIndicatorLens(PreLoadedModel model) {
        return model == MR_INDICATOR_GLOW || model == shellVariant(MR_INDICATOR_GLOW, true)
                || model == TRAIN_CONTROL_RED_ON || model == TRAIN_CONTROL_YELLOW_ON || model == TRAIN_CONTROL_GREEN_ON;
    }

    public static int tint(PreLoadedModel model, boolean emissive) {
        // Both layers must retain the daylight albedo. The second draw replaces
        // the first at the same depth, even when the cab around it is well lit.
        if (FACES.contains(model)) return blend(emissive ? NIGHT_FACE_EMISSION : 0xd9bd97, DAY_FACE_TINT, daylight());
        if (NEEDLES.contains(model)) return blend(emissive ? 0xab7a59 : 0xdfc39d, 0xf4f4f4, daylight());
        return -1;
    }
}

