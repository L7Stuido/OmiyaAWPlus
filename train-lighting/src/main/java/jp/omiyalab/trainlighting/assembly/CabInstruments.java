package jp.omiyalab.trainlighting.assembly;

import com.shanhaii.omiyadashpanels.instrument.InstrumentPack;
import com.shanhaii.omiyadashpanels.instrument.WorkshopNetwork;
import com.shanhaii.omiyadashpanels.trainpack.VehiclePack;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.fml.loading.FMLPaths;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/** Carry the DashPanels workshop's own content-addressed objects in the AW parent. */
final class CabInstruments {
    static final String CONTENT="OmiyaAssemblyInstruments";
    // InstrumentPack.LIMIT is inlined by javac against the installed addon.
    // Keep the file limit separate from the combined instrument archive.
    private static final int MODEL_BYTES = 50 * 1024 * 1024;
    private static final int ARCHIVE_BYTES = 64 * 1024 * 1024;
    static final Path DIRECTORY=CarLayout.DIRECTORY.resolve("instruments");
    static final Path LIBRARY=FMLPaths.GAMEDIR.get().resolve("omiya_instruments/objects");

    static InstrumentPack read(String key) throws IOException {
        return read(null,key);
    }

    static boolean combined(InstrumentPack pack) {
        if (pack == null || !pack.definition().template.name().equals("LEVER")) return false;
        // Read the optional extension from the archived spec, including on older DP APIs.
        var spec = new String(pack.files().get(InstrumentPack.SPEC), java.nio.charset.StandardCharsets.UTF_8);
        var combined = com.google.gson.JsonParser.parseString(spec).getAsJsonObject().get("combined");
        if (combined == null || combined.isJsonNull()) return false;
        var channels = pack.definition().channels;
        if (!combined.isJsonObject() || channels.size() < 2 || !"POWER".equals(channels.get(0).name)
                || !"BRAKE".equals(channels.get(1).name))
            throw new IllegalArgumentException("联合手柄前两路输出应为 POWER、BRAKE");
        return true;
    }

    static InstrumentPack read(Path root,String key) throws IOException {
        if (root==null && key.matches("[a-f0-9]{64}")) return InstrumentPack.load(FMLPaths.GAMEDIR.get(),key);
        Path base=root==null ? DIRECTORY : root.resolve("config/omiya_assembly/instruments");
        Path dir=base.resolve(key).normalize();
        if (!base.equals(dir.getParent())) throw new IOException("无效仪表目录");
        if (key.endsWith(".zip")) {
            if (Files.size(dir)>ARCHIVE_BYTES) throw new IOException("仪表包过大");
            var list=InstrumentPack.decode(Files.readAllBytes(dir));
            if (list.size()!=1) throw new IOException("每个仪表位请选择一个版本");
            return list.getFirst();
        }
        var spec=dir.resolve(InstrumentPack.SPEC);
        var model=dir.resolve(InstrumentPack.MODEL);
        if (Files.size(spec)>48000 || Files.size(model)>MODEL_BYTES)
            throw new IOException("仪表文件过大");
        return InstrumentPack.read(null,Map.of(InstrumentPack.SPEC,Files.readAllBytes(spec),
                InstrumentPack.MODEL,InstrumentPack.importModel(model)));
    }

    static void embed(CompoundTag parent, Collection<InstrumentPack> packs) throws IOException {
        if (packs.isEmpty()) return;
        var unique=new LinkedHashMap<String,InstrumentPack>();
        for (var pack:packs) unique.put(pack.hash(),pack);
        long size=unique.values().stream().mapToLong(p->p.model().length+p.files().get(InstrumentPack.SPEC).length).sum();
        if (size>ARCHIVE_BYTES) throw new IOException("单节仪表合计超过 64 MiB");
        var bytes = InstrumentPack.encode("cab",unique.values());
        if (bytes.length>ARCHIVE_BYTES) throw new IOException("单节仪表归档超过 64 MiB");
        parent.putByteArray(CONTENT,bytes);
    }

    static void restore(MinecraftServer server,CompoundTag parent) throws IOException {
        if (!parent.contains(CONTENT)) return;
        byte[] bytes=parent.getByteArray(CONTENT);
        parent.remove(CONTENT);
        if (bytes.length>ARCHIVE_BYTES) throw new IOException("仪表包过大");
        var packs=InstrumentPack.decode(bytes);
        InstrumentPack.install(server.getWorldPath(LevelResource.ROOT),packs);
        var assets=packs.stream().map(p->new VehiclePack.Asset(VehiclePack.Kind.INSTRUMENT,p.hash(),p.files())).toList();
        WorkshopNetwork.installed(server,new VehiclePack.Contents("cab",new byte[0],assets));
    }
}
