package jp.omiyalab.omiyadoors;

import com.mojang.logging.LogUtils;
import jp.omiyalab.omiyadoors.block.OmiyaDoorContent;
import jp.omiyalab.omiyadoors.compat.CreateCompat;
import jp.omiyalab.omiyadoors.compat.PhotomancyCompat;
import jp.omiyalab.omiyadoors.network.DoorNetwork;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import org.slf4j.Logger;

@Mod(OmiyaDoors.MOD_ID)
public final class OmiyaDoors {
    public static final String MOD_ID = "omiyadoors";
    public static final Logger LOGGER = LogUtils.getLogger();

    public OmiyaDoors(IEventBus modBus, ModContainer container) {
        OmiyaDoorContent.register(modBus);
        modBus.addListener(DoorNetwork::register);
        modBus.addListener(OmiyaDoors::commonSetup);
    }

    private static void commonSetup(FMLCommonSetupEvent event) {
        event.enqueueWork(() -> {
            PhotomancyCompat.tryRegister();
            CreateCompat.tryRegister();
        });
    }
}
