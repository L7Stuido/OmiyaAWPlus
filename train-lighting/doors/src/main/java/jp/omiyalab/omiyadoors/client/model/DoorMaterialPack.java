package jp.omiyalab.omiyadoors.client.model;

import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.*;
import net.minecraft.server.packs.repository.*;
import net.minecraft.server.packs.resources.IoSupplier;
import net.minecraft.world.flag.FeatureFlagSet;
import net.neoforged.neoforge.event.AddPackFindersEvent;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** Vanilla SimpleTexture and Iris resolve resources from the same live pack. */
public final class DoorMaterialPack extends AbstractPackResources {
    private static final String NAMESPACE = "omiyadoors";
    private static final Map<ResourceLocation, byte[]> FILES = new ConcurrentHashMap<>();
    private static final Map<ResourceLocation, Integer> REFERENCES = new java.util.HashMap<>();

    private DoorMaterialPack(PackLocationInfo info) {
        super(info);
    }

    public static void register(AddPackFindersEvent event) {
        if (event.getPackType() != PackType.CLIENT_RESOURCES) return;
        Component name = Component.literal("OmiyaDoors imported materials");
        var info =
                new PackLocationInfo(
                        "omiyadoors/materials", name, PackSource.BUILT_IN, Optional.empty());
        var pack =
                new Pack(
                        info,
                        new Pack.ResourcesSupplier() {
                            public PackResources openPrimary(PackLocationInfo location) {
                                return new DoorMaterialPack(location);
                            }

                            public PackResources openFull(
                                    PackLocationInfo location, Pack.Metadata metadata) {
                                return openPrimary(location);
                            }
                        },
                        new Pack.Metadata(
                                name, PackCompatibility.COMPATIBLE, FeatureFlagSet.of(), List.of()),
                        new PackSelectionConfig(true, Pack.Position.TOP, true));
        event.addRepositorySource(output -> output.accept(pack.hidden()));
    }

    static synchronized void retain(ResourceLocation base, Map<ResourceLocation, byte[]> files) {
        if (REFERENCES.merge(base, 1, Integer::sum) == 1) FILES.putAll(files);
    }

    static synchronized void release(ResourceLocation base, Set<ResourceLocation> files) {
        if (REFERENCES.computeIfPresent(base, (id, count) -> count == 1 ? null : count - 1) != null)
            return;
        files.forEach(FILES::remove);
        Minecraft client = Minecraft.getInstance();
        if (client != null) {
            DoorGlassPass.release(base);
            client.getTextureManager().release(base);
        }
    }

    public IoSupplier<InputStream> getRootResource(String... path) {
        return null;
    }

    public IoSupplier<InputStream> getResource(PackType type, ResourceLocation id) {
        return type == PackType.CLIENT_RESOURCES ? bytes(id) : null;
    }

    static IoSupplier<InputStream> bytes(ResourceLocation id) {
        byte[] bytes = FILES.get(id);
        return bytes == null ? null : () -> new ByteArrayInputStream(bytes);
    }

    public void listResources(
            PackType type, String namespace, String path, PackResources.ResourceOutput out) {
        if (type != PackType.CLIENT_RESOURCES || !NAMESPACE.equals(namespace)) return;
        FILES.forEach(
                (id, bytes) -> {
                    if (path.isEmpty() || id.getPath().startsWith(path + "/"))
                        out.accept(id, () -> new ByteArrayInputStream(bytes));
                });
    }

    public Set<String> getNamespaces(PackType type) {
        return type == PackType.CLIENT_RESOURCES ? Set.of(NAMESPACE) : Set.of();
    }

    public void close() {}
}
