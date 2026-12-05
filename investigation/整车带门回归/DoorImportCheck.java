import java.io.*;
import java.nio.file.*;
import java.util.*;
import com.google.gson.*;
import moe.plushie.armourers_workshop.builder.client.gui.advancedbuilder.document.DocumentImporter;
import moe.plushie.armourers_workshop.core.skin.*;
import moe.plushie.armourers_workshop.core.skin.part.*;
import moe.plushie.armourers_workshop.core.skin.property.*;
import moe.plushie.armourers_workshop.core.skin.door.IntegratedDoorSnapshot;
import moe.plushie.armourers_workshop.core.skin.serializer.*;
import moe.plushie.armourers_workshop.core.skin.serializer.importer.blockbench.*;
public class DoorImportCheck {
 static Map<String,SkinPart> nodes = new HashMap<>();
 static void walk(List<SkinPart> parts){for(var p:parts){Object id=p.properties().get("omiya:blockbench_node"); if(id!=null&&nodes.put((String)id,p)!=null)throw new AssertionError("duplicate id: "+id); walk(p.children());}}
 public static void main(String[] args)throws Exception{
   var fml = java.lang.invoke.MethodHandles.privateLookupIn(net.neoforged.fml.loading.FMLLoader.class, java.lang.invoke.MethodHandles.lookup());
   fml.findStaticVarHandle(net.neoforged.fml.loading.FMLLoader.class, "dist", net.neoforged.api.distmarker.Dist.class).set(net.neoforged.api.distmarker.Dist.CLIENT);
   var awInit = moe.plushie.armourers_workshop.compat.forge.AbstractForgeInitializer.class;
   java.lang.invoke.MethodHandles.privateLookupIn(awInit, java.lang.invoke.MethodHandles.lookup()).findStaticVarHandle(awInit, "MOD_EVENT_BUS", net.neoforged.bus.api.IEventBus.class).set(net.neoforged.bus.api.BusBuilder.builder().build());
   net.minecraft.SharedConstants.tryDetectVersion();net.minecraft.server.Bootstrap.bootStrap();
   System.out.println("Exporter class: "+BlockBenchExporter.class.getProtectionDomain().getCodeSource().getLocation());
   for(int k=1;k<args.length;k++){
    File f=new File(args[k]);
    var importer = new DocumentImporter(f, SkinTypes.BLOCK);
    var read = DocumentImporter.class.getDeclaredMethod("readSkinFromFile", File.class);
    var apply = DocumentImporter.class.getDeclaredMethod("apply", Skin.class);
    read.setAccessible(true);
    apply.setAccessible(true);
    var direct = new BlockBenchExporter(new BlockBenchPackReader(f).readPack()).export();
    var builder = (Skin) apply.invoke(importer, (Skin) read.invoke(importer, f));
    for(var skin : List.of(direct, builder)) {
    System.out.println("import path=" + (skin == direct ? "direct" : "builder-block"));
    ByteArrayOutputStream bytes=new ByteArrayOutputStream();SkinSerializer.writeToStream(skin,null,bytes);
    var reload=SkinSerializer.readFromStream(null,new ByteArrayInputStream(bytes.toByteArray()));
    nodes.clear();walk(reload.parts());
    System.out.println("file="+f.getName()+" animations="+reload.animations().size()+" nodeIds="+nodes.size()+" bytes="+bytes.size());
    int matched=0,doorIndexes=0;
    if(args[0].equals("candidate")){
      checkDoorRoles(f, reload);
      if (!reload.animations().isEmpty() && skin == builder) {
          checkVariant(reload);
          DoorPackCheck.run(reload);
          VehicleWorldCheck.run(reload);
          moe.plushie.armourers_workshop.builder.client.gui.advancedbuilder.panel.BuilderDoorCheck.run(reload);
      }
      var raw=JsonParser.parseString(Files.readString(f.toPath())).getAsJsonObject();var animations=raw.getAsJsonArray("animations");
      if(animations==null||animations.isEmpty()){if(!nodes.isEmpty())throw new AssertionError("static node metadata");}
      else for(var a:animations){var animation=a.getAsJsonObject();int idx=0;String name=animation.get("name").getAsString();
        for(var tr:animation.getAsJsonObject("animators").entrySet()){int track=idx++;var val=tr.getValue().getAsJsonObject();
         if(!"bone".equals(val.get("type").getAsString())||val.getAsJsonArray("keyframes").isEmpty())continue;
         var p=Objects.requireNonNull(nodes.get(tr.getKey()),tr.getKey());var refs=(List<?>)p.properties().get("omiya:blockbench_tracks");
         if(refs==null||refs.stream().map(SkinProperties.class::cast).noneMatch(r->Objects.equals(r.get("animationId"),animation.get("uuid").getAsString())&&Objects.equals(r.get("animationName"),name)&&Objects.equals(r.get("trackIndex"),track)))throw new AssertionError(name+" #"+track);
         if(name.contains("乘客门"))doorIndexes++;
         matched++;
        }}
      System.out.println("validated tracks="+matched+" front/rear passenger door tracks="+doorIndexes);
      // Strip only the new metadata; compare writer output to the installed importer using identical JVM settings.
      nodes.values().forEach(p->{p.properties().remove("omiya:blockbench_node");p.properties().remove("omiya:blockbench_tracks");});
    }
    bytes.reset();SkinSerializer.writeToStream(reload,null,bytes);
    System.out.println("normalized sha256="+HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(bytes.toByteArray())));
    }
   }
 }

 static void checkDoorRoles(File file, Skin skin) {
    var doors = moe.plushie.armourers_workshop.core.skin.door.IntegratedDoorCatalog.from(skin);
    if (skin.animations().isEmpty()) {
        if (!doors.isEmpty()) throw new AssertionError("Unexpected doors in static model");
        return;
    }
    if (!file.getName().contains("DZ38")) return;
    if (doors.size() != 3) throw new AssertionError("Expected three DZ38 door candidates: " + doors);
    for (String side : List.of("前", "后")) {
        var door = doors.stream().filter(d -> d.name().equals(side + "乘客门")).findFirst().orElseThrow();
        if (door.needsReview() || door.durationTicks() != 36) throw new AssertionError(door);
        var roles = door.nodes().stream().collect(java.util.stream.Collectors.groupingBy(
                n -> n.role().name(), java.util.stream.Collectors.counting()));
        if (!roles.equals(Map.of("LEAF", 1L, "BUTTON", 1L, "LINKAGE", 4L))) throw new AssertionError(roles);
    }
    var emergency = doors.stream().filter(d -> d.name().contains("安全门")).findFirst().orElseThrow();
    if (!emergency.needsReview() || !emergency.nodes().getFirst().role().name().equals("CANDIDATE"))
        throw new AssertionError(emergency);
 }

 static void checkVariant(Skin original) throws Exception {
    String old = IntegratedDoorSnapshot.readConfig(original.properties());
    String json = "{\"name\":\"" + "车".repeat(15990) + "🚆门".repeat(22000) + "\"}";
    Skin first = IntegratedDoorSnapshot.copyWithConfig(original, json);
    Skin second = IntegratedDoorSnapshot.copyWithConfig(original, "{\"groups\":[]}");
    if (!old.equals(IntegratedDoorSnapshot.readConfig(original.properties()))
            || !json.equals(IntegratedDoorSnapshot.readConfig(first.properties()))
            || json.equals(IntegratedDoorSnapshot.readConfig(second.properties()))) throw new AssertionError("shared vehicle config");
    var stream = new ByteArrayOutputStream();
    SkinSerializer.writeToStream(first, null, stream);
    Skin loaded = SkinSerializer.readFromStream(null, new ByteArrayInputStream(stream.toByteArray()));
    if (!json.equals(IntegratedDoorSnapshot.readConfig(loaded.properties()))) throw new AssertionError("v20 snapshot changed");
    var nbtBytes = new ByteArrayOutputStream();
    net.minecraft.nbt.NbtIo.writeCompressed(first.properties().serializeNBT(), nbtBytes);
    var loadedTag = net.minecraft.nbt.NbtIo.readCompressed(new ByteArrayInputStream(nbtBytes.toByteArray()),
            net.minecraft.nbt.NbtAccounter.unlimitedHeap());
    if (!json.equals(IntegratedDoorSnapshot.readConfig(new SkinProperties(loadedTag)))) throw new AssertionError("NBT snapshot changed");
 }
}
