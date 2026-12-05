package jp.omiyalab.trainlighting.mixin;

import net.irisshaders.iris.gl.shader.GlShader;
import org.lwjgl.opengl.GL11;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Mixin(value = GlShader.class, remap = false)
abstract class IrisLightCompilation {
    @ModifyVariable(method = "createShader", at = @At("HEAD"), argsOnly = true, ordinal = 1)
    private static String omiya$compileVehicleLights(String source) {
        // Iris consumes pack pragmas during preprocessing. Add the NVIDIA hint to its final GLSL.
        if (!source.contains("omiyaFixedDisk(") || !source.contains("omiyaDoorTransmission(")) return source;
        String vendor = GL11.glGetString(GL11.GL_VENDOR);
        if (vendor == null || !vendor.startsWith("NVIDIA")) return source;
        int versionEnd = source.indexOf('\n');
        if (versionEnd < 0 || !source.startsWith("#version")) return source;
        return source.substring(0, versionEnd + 1) + "#pragma optionNV(inline 0)\n" + source.substring(versionEnd + 1);
    }
}
