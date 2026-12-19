package jp.omiyalab.trainlighting.assembly;

import com.crystaelix.simurail.addon.bbmodel.BbModelPackages;
import com.crystaelix.simurail.addon.client.bbmodel.BbModelLibrary;
import jp.omiyalab.trainlighting.vehiclepack.VehiclePackClient;
import moe.plushie.armourers_workshop.builder.client.gui.advancedbuilder.document.DocumentImporter;
import moe.plushie.armourers_workshop.core.skin.Skin;
import moe.plushie.armourers_workshop.core.skin.SkinTypes;
import net.minecraft.client.Minecraft;
import net.minecraft.nbt.CompoundTag;
import net.neoforged.fml.loading.FMLPaths;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.function.Consumer;

import static jp.omiyalab.trainlighting.assembly.VehicleArchive.Unit;

/** The manifest and its generated blueprints form one immutable import. */
public record VehicleProject(VehicleArchive manifest, Path root, boolean reused) {
    private static final String MODELS = "config/omiya_simurail/models/";

    public static synchronized VehicleProject open(Path zip) throws IOException {
        if (!Minecraft.getInstance().isSameThread()) throw new IOException("请在客户端线程执行整车导入");
        var library = Files.createDirectories(FMLPaths.GAMEDIR.get().resolve("omiya_vehicle_projects"));
        var staging = Files.createTempDirectory(library,".incoming-");
        var added = new ArrayList<Path>();
        boolean committed = false;
        try {
            var input = Files.createDirectory(staging.resolve("source"));
            var manifest = VehicleArchive.unpack(zip,input);
            var target = library.resolve(manifest.hash());
            var project = new VehicleProject(manifest,input,false);
            project.installModels(added);
            if (Files.isDirectory(target)) {
                var cached = new VehicleProject(manifest,target.resolve("source"),true);
                cached.verify(input);
                committed = true;
                return cached;
            }
            var blueprints = Files.createDirectory(staging.resolve("blueprints"));
            var hashes = new ArrayList<String>();
            long total=Files.size(input.resolve("manifest.json"));
            for (var unit : manifest.units()) {
                try {
                    var layout = project.layout(unit);
                    var file = CarBlueprint.export(project.skin(unit),layout,blueprints,project.identity(unit));
                    if (Files.size(file)>16L*1024*1024)
                        throw new IOException("单张压缩蓝图超过 Sable 工具 16 MiB 上限");
                    if (!file.getFileName().toString().equals(unit.id()+".nbt"))
                        throw new IOException("单元名称不能用作蓝图文件名");
                    total+=Files.size(file);
                    if (total>512L*1024*1024) throw new IOException("整车运行档案超过 512 MiB");
                    hashes.add(VehicleArchive.sha(file));
                } catch (Exception e) {
                    throw new IOException(unit.id()+" · "+e.getMessage(),e);
                }
            }
            Files.write(staging.resolve("blueprints.sha256"),hashes);
            Files.move(staging,target,StandardCopyOption.ATOMIC_MOVE);
            committed = true;
            return new VehicleProject(manifest,target.resolve("source"),false);
        } finally {
            if (!committed && !added.isEmpty()) {
                for (var dir : added) removeTree(dir);
                BbModelLibrary.reloadConfiguredModels();
            }
            if (Files.exists(staging)) removeTree(staging);
        }
    }

    private void verify(Path input) throws IOException {
        for (String file : manifest.files()) {
            if (Files.mismatch(root.resolve(file),input.resolve(file))!=-1)
                throw new IOException("版本缓存损坏 "+file);
        }
        if (Files.mismatch(root.resolve("manifest.json"),input.resolve("manifest.json"))!=-1)
            throw new IOException("版本清单损坏");
        verifyBlueprints();
    }

    private void verifyBlueprints() throws IOException {
        var hashes=Files.readAllLines(root.resolveSibling("blueprints.sha256"));
        if (hashes.size()!=manifest.units().size()) throw new IOException("蓝图缓存数量不符");
        for (int i=0; i<hashes.size(); i++) {
            var unit=manifest.units().get(i);
            if (!hashes.get(i).equals(VehicleArchive.sha(blueprint(unit))))
                throw new IOException("蓝图缓存损坏 "+unit.id());
        }
    }

    private Path blueprint(Unit unit) {
        return root.resolveSibling("blueprints").resolve(unit.id()+".nbt");
    }

    private void installModels(List<Path> added) throws IOException {
        var base=BbModelLibrary.configuredDirectory();
        Files.createDirectories(base);
        var ids=new HashSet<String>();
        for (String key : manifest.files()) {
            if (!key.startsWith(MODELS)) continue;
            var relative=Path.of(key.substring(MODELS.length()));
            var id=relative.getName(0).toString();
            if (!BbModelPackages.isId(id) || relative.getNameCount()!=2)
                throw new IOException("OSP 模型目录无效 "+key);
            ids.add(id);
        }
        for (String id : ids) {
            var source=root.resolve(MODELS+id);
            var target=base.resolve(id);
            var model=BbModelPackages.findBbmodel(source);
            if (model==null) throw new IOException("缺少 OSP 模型 "+id);
            for (var existing : List.of(target,base.resolveSibling("shared").resolve(id))) {
                if (Files.exists(existing)) compareDirectory(source,existing,id);
            }
            if (Files.exists(target)) continue;
            var copy=Files.createTempDirectory(root.getParent(),"osp-");
            try (var files=Files.list(source)) {
                for (var file : files.toList()) Files.copy(file,copy.resolve(file.getFileName()));
            }
            Files.move(copy,target);
            added.add(target);
        }
        if (added.isEmpty()) BbModelLibrary.loadConfiguredModels();
        else BbModelLibrary.reloadConfiguredModels();
        for (String id : ids) if (!BbModelLibrary.isRenderable(id)) throw new IOException("OSP 模型解析失败 "+id);
    }

    private static void compareDirectory(Path source,Path existing,String id) throws IOException {
        try (var input=Files.list(source); var current=Files.list(existing)) {
            var files=input.toList();
            if (files.size()!=current.count()) throw new IOException("本机已有不同内容的 OSP 模型 "+id);
            for (var file : files) {
                var other=existing.resolve(file.getFileName());
                if (!Files.isRegularFile(other) || Files.mismatch(file,other)!=-1)
                    throw new IOException("OSP 同 ID 文件冲突 "+file.getFileName());
            }
        }
    }

    CarLayout layout(Unit unit) throws IOException {
        var layout=CarLayout.load(root.resolve(unit.layout()),root);
        if (!unit.id().equals(layout.name)) throw new IOException("装配表 name 与单元 ID 不同");
        for (var part : layout.parts) {
            requireModel(part.model);
            var gangway=part.gangway();
            if (gangway!=null && gangway.has("model")) requireModel(gangway.get("model").getAsString());
        }
        return layout;
    }

    private void requireModel(String id) throws IOException {
        if (!id.isEmpty() && (!BbModelPackages.isId(id) || !Files.isDirectory(root.resolve(MODELS+id))))
            throw new IOException("工程缺少分件 "+id);
    }

    Skin skin(Unit unit) throws IOException {
        return new DocumentImporter(root.resolve(unit.model()).toFile(), SkinTypes.BLOCK).readVehicle(root);
    }

    private CompoundTag identity(Unit unit) {
        var tag=new CompoundTag();
        tag.putString("id",manifest.id());
        tag.putString("revision",manifest.revision());
        tag.putString("sha256",manifest.hash());
        tag.putString("unit",unit.id());
        tag.putDouble("z",unit.z());
        tag.putBoolean("flip",unit.flip());
        return tag;
    }

    public synchronized List<Path> export(Consumer<String> status) throws IOException {
        verifyBlueprints();
        var destination=Files.createDirectories(FMLPaths.GAMEDIR.get().resolve("Sable-Schematics"));
        var staging=Files.createTempDirectory(destination,".vehicle-");
        var created=new ArrayList<Path>();
        var result=new ArrayList<Path>();
        try {
            for (var unit : manifest.units()) {
                var file=blueprint(unit);
                var target=destination.resolve(file.getFileName());
                if (Files.exists(target) && Files.mismatch(target,file)!=-1)
                    target=destination.resolve(unit.id()+"-"+manifest.hash().substring(0,12)+".nbt");
                if (Files.exists(target)) {
                    if (Files.mismatch(target,file)!=-1) throw new IOException("蓝图已存在且内容不同 "+target.getFileName());
                } else Files.copy(file,staging.resolve(target.getFileName()));
                result.add(target);
            }
            for (var target : result) {
                var source=staging.resolve(target.getFileName());
                if (Files.exists(source)) created.add(Files.move(source,target));
            }
        } catch (IOException e) {
            for (var path : created) Files.deleteIfExists(path);
            throw e;
        } finally {
            removeTree(staging);
        }
        status.accept("已导出 "+result.size()+" 张，正在发布");
        VehiclePackClient.publish(root,status);
        return List.copyOf(result);
    }

    private static void removeTree(Path path) throws IOException {
        try (var stream=Files.walk(path)) {
            for (var file : stream.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(file);
        }
    }
}
