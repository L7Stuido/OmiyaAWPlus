package jp.omiyalab.trainlighting.vehiclepack;

import dev.rew1nd.sableschematicapi.blueprint.SableBlueprint;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import net.neoforged.fml.ModList;

import java.io.IOException;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

final class PackValidation {
    static CompletableFuture<PackIndex.Manifest> validate(PackStore store, PackIndex index) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                var manifest = PackIndex.Manifest.read(store.object(index.assets().getFirst()));
                if (manifest.units().size() + 1 != index.assets().size()) throw new IOException("清单与蓝图数量不同");
                if (!ModList.get().isLoaded("sable_schematic_api")) throw new IOException("缺少 Sable 蓝图模组");
                for (String mod : manifest.requires())
                    if (!ModList.get().isLoaded(mod)) throw new IOException("缺少模组 " + mod);
                for (int i = 0; i < manifest.units().size(); i++) {
                    String unit = manifest.units().get(i);
                    try {
                        checkBlueprint(store.object(index.assets().get(i + 1)), index.hash(), manifest, unit);
                    } catch (Exception e) {
                        throw new IOException(unit + " · " + e.getMessage(), e);
                    }
                }
                return manifest;
            } catch (IOException e) {
                throw new CompletionException(e);
            }
        }, PackTransfer.WORKER);
    }

    private static void checkBlueprint(Path path, String hash, PackIndex.Manifest manifest, String unit) throws IOException {
        var tag = NbtIo.readCompressed(path, NbtAccounter.create(256L * 1024 * 1024));
        var levels = tag.getList("sub_levels", Tag.TAG_COMPOUND);
        var blueprint = SableBlueprint.load(tag);
        if (levels.size() != 1 || blueprint.subLevels().size() != 1)
            throw new IOException("需要一张单刚体蓝图");
        var level = blueprint.subLevels().getFirst();
        if (level.blocks().isEmpty() || level.blocks().size() > 65536 || !level.entities().isEmpty()
                || !level.unavailablePaletteIds().isEmpty()
                || level.blocks().size() != levels.getCompound(0).getList("blocks", Tag.TAG_COMPOUND).size())
            throw new IOException("方块、实体或调色板无效");
        var positions = new HashSet<BlockPos>();
        int parent = -1;
        for (var block : level.blocks()) {
            var pos = block.localPos();
            if (!positions.add(pos) || pos.distSqr(BlockPos.ZERO) > 384.0 * 384.0)
                throw new IOException("方块坐标重复或越界");
            if (pos.equals(BlockPos.ZERO)) parent = block.blockEntityDataId();
        }
        if (parent < 0 || parent >= level.blockEntities().size()) throw new IOException("缺少车体父格");
        var owner = level.blockEntities().get(parent);
        var pack = owner.getCompound("OmiyaAssemblyMounts").getCompound("VehiclePack");
        if (!"armourers_workshop:skinnable".equals(owner.getString("id"))
                || !manifest.id().equals(pack.getString("id")) || !manifest.revision().equals(pack.getString("revision"))
                || !unit.equals(pack.getString("unit")) || !hash.equals(pack.getString("sha256")))
            throw new IOException("车体父格与清单身份不符");
        int skinSize = owner.getByteArray("OmiyaAssemblySkin").length;
        if (skinSize == 0 || skinSize > 50 * 1024 * 1024
                || owner.getByteArray("OmiyaAssemblyInstruments").length > 64 * 1024 * 1024)
            throw new IOException("车皮或仪表缺失或超限");
    }
}
