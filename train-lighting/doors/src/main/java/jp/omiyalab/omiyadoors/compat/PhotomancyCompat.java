package jp.omiyalab.omiyadoors.compat;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import jp.omiyalab.omiyadoors.OmiyaDoors;
import jp.omiyalab.omiyadoors.animation.DoorDefinition;
import jp.omiyalab.omiyadoors.asset.DoorAssetStore;
import jp.omiyalab.omiyadoors.block.ConfigurableDoorBlockEntity;
import jp.omiyalab.omiyadoors.block.OmiyaDoorContent;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.fml.ModList;

/**
 * Optional Sable Photomancy ({@code sable_schematic_api}) hook.
 *
 * <p>Door state already lives in ordinary block-entity NBT, so Photomancy's default
 * exporter/placer already round-trips it. This reflection-only mapper keeps the
 * compiled jar free of Photomancy/Sable types while still:
 * <ul>
 *   <li>writing compact {@code DoorDefinition} (hashes, not gzip meshes) into blueprints;</li>
 *   <li>hydrating meshes from {@code omiyadoors/cache} after paste;</li>
 *   <li>re-seating the transition clock after a blueprint paste on a Sable body.</li>
 * </ul>
 */
public final class PhotomancyCompat {
    private static final String MOD_ID = "sable_schematic_api";
    private static final String REGISTRY = "dev.rew1nd.sableschematicapi.api.blueprint.SableBlueprintMapperRegistry";
    private static final String MAPPER = "dev.rew1nd.sableschematicapi.api.blueprint.SableBlueprintBlockMapper";

    private PhotomancyCompat() {}

    public static void tryRegister() {
        if (!ModList.get().isLoaded(MOD_ID)) {
            OmiyaDoors.LOGGER.info("Photomancy not present; door NBT still saves through vanilla block entities.");
            return;
        }
        try {
            Class<?> mapperType = Class.forName(MAPPER);
            Class<?> registryType = Class.forName(REGISTRY);
            Object mapper = Proxy.newProxyInstance(
                mapperType.getClassLoader(),
                new Class<?>[] {mapperType},
                new DoorMapper()
            );
            registryType.getMethod("register", net.minecraft.world.level.block.entity.BlockEntityType.class, mapperType)
                .invoke(null, OmiyaDoorContent.CONFIGURABLE_DOOR_BE.get(), mapper);
            registryType.getMethod("register", net.minecraft.world.level.block.Block.class, mapperType)
                .invoke(null, OmiyaDoorContent.CONFIGURABLE_DOOR.get(), mapper);
            OmiyaDoors.LOGGER.info("Registered Photomancy mappers for configurable doors.");
        } catch (Throwable exception) {
            OmiyaDoors.LOGGER.warn("Photomancy mapper was skipped: {}", exception.toString());
        }
    }

    private static final class DoorMapper implements InvocationHandler {
        @Override
        public Object invoke(Object proxy, Method method, Object[] args) {
            String name = method.getName();
            if (name.equals("save")) {
                CompoundTag tag = args != null && args.length > 1 && args[1] instanceof CompoundTag source
                    ? source.copy() : new CompoundTag();
                ConfigurableDoorBlockEntity door = doorFrom(args);
                DoorDefinition definition = door != null
                    ? door.definition()
                    : DoorDefinition.load(tag.getCompound("DoorDefinition"));
                DoorAssetStore.put(definition);
                tag.put("DoorDefinition", DoorAssetStore.hydrate(definition).saveCompact());
                return tag;
            }
            if (name.equals("beforeLoadBlockEntity") && args != null && args.length >= 2
                && args[1] instanceof CompoundTag tag && tag.contains("DoorDefinition")) {
                DoorDefinition definition = DoorDefinition.load(tag.getCompound("DoorDefinition"));
                DoorAssetStore.put(definition);
                tag.put("DoorDefinition", DoorAssetStore.hydrate(definition).save());
            }
            if (name.equals("afterLoadBlockEntity") && args != null && args.length >= 2
                && args[1] instanceof ConfigurableDoorBlockEntity door) {
                door.onBlueprintRestored();
            }
            if (name.equals("equals")) return proxy == args[0];
            if (name.equals("hashCode")) return System.identityHashCode(proxy);
            if (name.equals("toString")) return "OmiyaDoorsPhotomancyMapper";
            Class<?> type = method.getReturnType();
            if (type == boolean.class) return false;
            if (type == int.class) return 0;
            if (type == CompoundTag.class && args != null && args.length > 1 && args[1] instanceof CompoundTag tag) {
                return tag;
            }
            if (BlockEntity.class.isAssignableFrom(type)) return args != null && args.length > 1 ? args[1] : null;
            return null;
        }

        private static ConfigurableDoorBlockEntity doorFrom(Object[] args) {
            if (args == null) return null;
            for (Object arg : args) {
                if (arg instanceof ConfigurableDoorBlockEntity door) return door;
            }
            if (args.length > 0 && args[0] != null) {
                try {
                    Object be = args[0].getClass().getMethod("blockEntity").invoke(args[0]);
                    if (be instanceof ConfigurableDoorBlockEntity door) return door;
                } catch (ReflectiveOperationException ignored) {
                }
            }
            return null;
        }
    }
}
