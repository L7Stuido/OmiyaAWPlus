package jp.omiyalab.trainlighting;

import net.irisshaders.iris.Iris;
import net.irisshaders.iris.api.v0.IrisApi;
import net.irisshaders.iris.shaderpack.loading.ProgramId;
import net.irisshaders.iris.shaderpack.programs.ProgramSet;
import net.irisshaders.iris.shaderpack.programs.ProgramSource;

/** Sends visible, powered lens texels through Revelation's ordinary HDR scene and bloom. */
public final class LampBloom {
    private LampBloom() {}

    public static int packedLight(double excess, float glow) {
        if (!(excess > 0) || !GaugeBacklight.activeOnSurface() || !IrisSupport.available()) return 0;
        // A single depth-tested lens carries both its visible emission and the excess for bloom.
        double radiance = Math.min(glow + excess, 1200);
        int code = (int)Math.round(255 * Math.log1p(radiance) / Math.log(1201));
        return code == 0 ? 0 : (4096 << 16) | (4096 + code);
    }

    private static final class IrisSupport {
        private static ProgramSet last;
        private static boolean supported;

        static boolean available() {
            if (IrisApi.getInstance().isRenderingShadowPass()) return false;
            var pack = Iris.getCurrentPack().orElse(null);
            if (pack == null) return false;
            var programs = pack.getProgramSet(Iris.getCurrentDimension());
            if (programs != last) {
                supported = programs.get(ProgramId.Block).flatMap(ProgramSource::getVertexSource)
                        .filter(source -> source.contains("omiyaLensCode")).isPresent();
                last = programs;
            }
            return supported;
        }
    }
}
