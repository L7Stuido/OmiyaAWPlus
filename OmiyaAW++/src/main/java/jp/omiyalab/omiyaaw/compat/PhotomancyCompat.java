package jp.omiyalab.omiyaaw.compat;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import jp.omiyalab.omiyaaw.OmiyaAW;
import jp.omiyalab.omiyaaw.block.OmiyaAWContent;
import jp.omiyalab.omiyaaw.block.PlacedModelBlockEntity;
import jp.omiyalab.omiyaaw.block.WorkshopBlockEntity;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.fml.ModList;

public final class PhotomancyCompat {
    private static final String MOD_ID = "sable_schematic_api";
    private static final String REGISTRY = "dev.rew1nd.sableschematicapi.api.blueprint.SableBlueprintMapperRegistry";
    private static final String MAPPER = "dev.rew1nd.sableschematicapi.api.blueprint.SableBlueprintBlockMapper";

    private PhotomancyCompat() {}

    public static void tryRegister() {
        if (!ModList.get().isLoaded(MOD_ID)) {
            OmiyaAW.LOGGER.info("Photomancy not present; skin NBT still saves through vanilla block entities.");
            return;
        }
        try {
            Class<?> mapperType = Class.forName(MAPPER);
            Class<?> registryType = Class.forName(REGISTRY);
            register(registryType, mapperType, OmiyaAWContent.WORKSHOP_BE.get(), OmiyaAWContent.WORKSHOP.get());
            register(registryType, mapperType, OmiyaAWContent.PLACED_MODEL_BE.get(), OmiyaAWContent.PLACED_MODEL.get());
            OmiyaAW.LOGGER.info("Registered Photomancy mappers for OmiyaAW++.");
        } catch (Throwable exception) {
            OmiyaAW.LOGGER.warn("Photomancy mapper was skipped: {}", exception.toString());
        }
    }

    private static void register(Class<?> registryType, Class<?> mapperType, Object be, Object block) throws Exception {
        Object mapper = Proxy.newProxyInstance(mapperType.getClassLoader(), new Class<?>[] {mapperType}, new Mapper());
        registryType.getMethod("register", net.minecraft.world.level.block.entity.BlockEntityType.class, mapperType)
            .invoke(null, be, mapper);
        registryType.getMethod("register", net.minecraft.world.level.block.Block.class, mapperType)
            .invoke(null, block, mapper);
    }

    private static final class Mapper implements InvocationHandler {
        @Override
        public Object invoke(Object proxy, Method method, Object[] args) {
            String name = method.getName();
            if (name.equals("save")) return args != null && args.length > 1 ? args[1] : null;
            if (name.equals("afterLoadBlockEntity") && args != null && args.length >= 2) {
                if (args[1] instanceof WorkshopBlockEntity workshop) workshop.onBlueprintRestored();
                if (args[1] instanceof PlacedModelBlockEntity placed) placed.onBlueprintRestored();
            }
            if (name.equals("equals")) return proxy == args[0];
            if (name.equals("hashCode")) return System.identityHashCode(proxy);
            if (name.equals("toString")) return "OmiyaAWPhotomancyMapper";
            Class<?> type = method.getReturnType();
            if (type == boolean.class) return false;
            if (type == int.class) return 0;
            if (type == CompoundTag.class && args != null && args.length > 1 && args[1] instanceof CompoundTag tag) {
                return tag;
            }
            if (BlockEntity.class.isAssignableFrom(type)) return args != null && args.length > 1 ? args[1] : null;
            return null;
        }
    }
}
