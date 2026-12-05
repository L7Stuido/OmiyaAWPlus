import com.shanhaii.omiyadashpanels.trainpack.VehiclePack;
import com.shanhaii.omiyadashpanels.trainpack.VehiclePackInstaller;
import moe.plushie.armourers_workshop.core.data.DataManager;
import moe.plushie.armourers_workshop.core.skin.Skin;
import moe.plushie.armourers_workshop.core.skin.door.IntegratedDoorSnapshot;
import moe.plushie.armourers_workshop.core.skin.door.IntegratedDoorAudio;
import moe.plushie.armourers_workshop.core.skin.door.IntegratedDoorCatalog;
import jp.omiyalab.omiyadoors.animation.DoorSound;
import jp.omiyalab.omiyadoors.animation.SoundPayload;
import jp.omiyalab.omiyadoors.animation.VehicleDoorState;
import moe.plushie.armourers_workshop.core.skin.serializer.SkinSerializer;
import net.minecraft.nbt.*;

import java.io.*;
import java.nio.file.*;
import java.util.*;

/** Runs the installed vehicle pack collector and installer in separate disposable game directories. */
public final class DoorPackCheck {
    static void run(Skin skin) throws Exception {
        Path sender = Files.createDirectories(Path.of("sourceGame"));
        Path target = Files.createDirectories(Path.of("emptyGame"));
        Path db = sender.resolve("saves/one/skin-database/objects/door_fixture/1");
        Files.createDirectories(db.getParent());
        String doorId = IntegratedDoorCatalog.from(skin).stream()
                .filter(door -> door.name().equals("前乘客门")).findFirst().orElseThrow().id();
        byte[] ogg;
        try (var in = Objects.requireNonNull(skin.getClass().getResourceAsStream(
                "/assets/armourers_workshop/sounds/paint/paint1.ogg"))) {
            ogg = in.readAllBytes();
        }
        var custom = new DoorSound("我的关门声.ogg", SoundPayload.compress(ogg), .65f, 1.2f);
        var config = new CompoundTag();
        var settings = new CompoundTag();
        settings.put("openSound", custom.saveCompact());
        settings.put("closeSound", custom.saveCompact());
        settings.putInt("durationTicks", 36);
        var doors = new CompoundTag();
        doors.put(doorId, settings);
        config.put("doors", doors);
        DoorBlueprintCheck.configureGroups(skin, config);
        IntegratedDoorAudio.store(config, custom);
        IntegratedDoorAudio.store(config, custom);
        if (config.getCompound("sounds").size() != 1) throw new AssertionError("duplicated OGG");
        try (var output = Files.newOutputStream(db)) {
            SkinSerializer.writeToStream(IntegratedDoorSnapshot.copyWithConfig(skin, config.toString()), null, output);
        }
        var descriptor = new CompoundTag();
        descriptor.putString("Identifier","db:door_fixture");
        var entity = new CompoundTag();
        entity.putString("id","armourers_workshop:skinnable");
        entity.put("Skin",descriptor);
        var initial = new VehicleDoorState(List.of(new VehicleDoorState.Door(doorId, 36, true)), List.of());
        initial.manual(doorId, 100);
        var motion = new CompoundTag();
        motion.put("Doors", initial.save(118));
        motion.putLong("At", 118);
        entity.put("OmiyaDoorMotion", motion);
        entity.putBoolean("OmiyaDoorsPresent", true);
        var blueprint = DoorBlueprintCheck.run(skin, config, entity);
        var sourceFile = sender.resolve("dz38.nbt");
        Files.write(sourceFile, VehiclePack.writeBlueprint(blueprint));
        var archive = VehiclePack.encode(VehiclePack.collect(sourceFile, sender, sender.resolve("saves/one")));
        var unpacked = VehiclePack.decode(archive);
        if (unpacked.assets().size() != 1 || unpacked.assets().getFirst().kind()!=VehiclePack.Kind.SKIN)
            throw new AssertionError("missing/duplicate skin in pack");
        var manager = DataManager.getInstance();
        var freshDb = target.resolve("saves/copy/skin-database");
        Files.createDirectories(freshDb);
        manager.connect(freshDb.toFile());
        try {
            VehiclePackInstaller.installFiles(unpacked, target, target.resolve("saves/copy"));
            var remaps = VehiclePackInstaller.installSkins(unpacked);
            // The local AW database writes bytes on its IO executor.
            for (int attempts = 0; ; attempts++) {
                try { VehiclePackInstaller.verifySkins(unpacked, remaps); break; }
                catch (Exception pending) { if (attempts >= 100) throw pending; Thread.sleep(40); }
            }
            var restored = jp.omiyalab.trainlighting.vehicle.PlacedDoors.readLegacyDatabaseSkin(remaps.get("db:door_fixture"));
            if (restored == null) throw new AssertionError("cold pre-port-index vehicle pack cannot resolve door model");
            var importedConfig = IntegratedDoorSnapshot.readTag(restored.properties());
            if (!importedConfig.equals(config))
                throw new AssertionError("restored skin lost door settings");
            for (String key : List.of("openSound", "closeSound")) {
                var cue = IntegratedDoorAudio.resolve(importedConfig, importedConfig.getCompound("doors")
                        .getCompound(doorId).getCompound(key));
                if (!cue.hash().equals(custom.hash()) || cue.pending() || cue.volume() != .65f || cue.pitch() != 1.2f
                        || !Arrays.equals(ogg, SoundPayload.decompress(cue.data())))
                    throw new AssertionError("custom OGG changed: " + key);
            }
            var saved = VehiclePackInstaller.saveBlueprint(unpacked, remaps, target);
            var restoredBlueprint = VehiclePack.readBlueprint(Files.readAllBytes(saved));
            if (!blueprint.getCompound("global_extra_data").equals(restoredBlueprint.getCompound("global_extra_data")))
                throw new AssertionError("vehicle pack changed cable endpoints");
            var restoredRefs = VehiclePack.references(restoredBlueprint);
            if (!restoredRefs.skins().equals(Set.copyOf(remaps.values()))) throw new AssertionError("stale skin id");
            var restoredMotion = restoredBlueprint.getList("sub_levels", Tag.TAG_COMPOUND).getCompound(0)
                    .getList("block_entities", Tag.TAG_COMPOUND).getCompound(0).getCompound("OmiyaDoorMotion");
            var copy = new VehicleDoorState(List.of(new VehicleDoorState.Door(doorId, 36, true)), List.of());
            copy.restore(restoredMotion.getCompound("Doors"), 1000);
            if (copy.progress(doorId, 1000) != .5 || copy.progress(doorId, 1009) != .75)
                throw new AssertionError("pasted motion lost saved progress");
            System.out.println("vehicle pack clean database round trip passed; assets=" + unpacked.assets().size()
                    + " OGG=" + ogg.length + " bytes hash=" + custom.hash() + " copied motion=.50->.75");
        } finally { manager.disconnect(); }
    }
}
