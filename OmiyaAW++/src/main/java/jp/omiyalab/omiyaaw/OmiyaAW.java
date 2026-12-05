package jp.omiyalab.omiyaaw;

import com.mojang.logging.LogUtils;
import jp.omiyalab.omiyaaw.block.OmiyaAWContent;
import jp.omiyalab.omiyaaw.compat.PhotomancyCompat;
import jp.omiyalab.omiyaaw.network.WorkshopNetwork;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import org.slf4j.Logger;

@Mod(OmiyaAW.MOD_ID)
public final class OmiyaAW {
    public static final String MOD_ID = "omiyaaw";
    public static final Logger LOGGER = LogUtils.getLogger();

    public OmiyaAW(IEventBus modBus, ModContainer container) {
        OmiyaAWContent.register(modBus);
        modBus.addListener(WorkshopNetwork::register);
        modBus.addListener(OmiyaAW::commonSetup);
    }

    private static void commonSetup(FMLCommonSetupEvent event) {
        event.enqueueWork(PhotomancyCompat::tryRegister);
    }
}
