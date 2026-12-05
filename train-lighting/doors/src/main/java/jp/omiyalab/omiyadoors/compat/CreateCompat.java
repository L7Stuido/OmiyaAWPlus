package jp.omiyalab.omiyadoors.compat;

import jp.omiyalab.omiyadoors.OmiyaDoors;
import net.neoforged.fml.ModList;

public final class CreateCompat {
    private static final String MOD_ID = "create";
    private static final String BEHAVIOURS = "jp.omiyalab.omiyadoors.compat.create.CreateDoorBehaviours";

    private CreateCompat() {}

    public static void tryRegister() {
        if (!ModList.get().isLoaded(MOD_ID)) {
            OmiyaDoors.LOGGER.info("Create not present; configurable doors stay world/Sable only.");
            return;
        }
        try {
            Class.forName(BEHAVIOURS).getMethod("register").invoke(null);
            OmiyaDoors.LOGGER.info("Registered Create contraption behaviours for configurable doors.");
        } catch (Throwable exception) {
            OmiyaDoors.LOGGER.warn("Create door adapter was skipped: {}", exception.toString());
        }
    }
}
