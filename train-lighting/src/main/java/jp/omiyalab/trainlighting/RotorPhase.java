package jp.omiyalab.trainlighting;

import com.shanhaii.dashpanels.reverser.content.RedRotorLightModule;
import net.minecraft.Util;
import net.minecraft.world.phys.Vec3;

final class RotorPhase {
    private static final boolean CONFIGURABLE = hasSpinAngle();

    private static boolean hasSpinAngle() {
        try {
            RedRotorLightModule.class.getMethod("spinAngle", double.class);
            return true;
        } catch (NoSuchMethodException oldAddon) {
            return false;
        }
    }

    static Vec3 direction(RedRotorLightModule preview, double ticks) {
        // 108/109 rotate the two beams from the system clock at 60 RPM.
        float degrees = CONFIGURABLE ? preview.spinAngle(ticks) : (Util.getMillis() % 1000L) * .36f;
        double radians = Math.toRadians(degrees);
        return new Vec3(-Math.sin(radians), 0, -Math.cos(radians));
    }
}
