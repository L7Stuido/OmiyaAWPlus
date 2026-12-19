package jp.omiyalab.trainlighting;

import net.neoforged.fml.common.Mod;

@Mod("omiya_train_lighting")
public final class TrainLighting {
    public TrainLighting(net.neoforged.bus.api.IEventBus bus) {
        var mods = net.neoforged.fml.ModList.get();
        if (mods.isLoaded("armourers_workshop") && mods.isLoaded("omiyadoors")) {
            jp.omiyalab.trainlighting.vehicle.SurfaceTools.register(bus);
            bus.addListener(moe.plushie.armourers_workshop.core.skin.door.IntegratedDoorSample::register);
            bus.addListener(jp.omiyalab.trainlighting.vehicle.VehicleDoorSounds::register);
            bus.addListener(jp.omiyalab.trainlighting.vehicle.VehicleDoorSync::register);
            net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener(jp.omiyalab.trainlighting.vehicle.DoorOverlap::finish);
            bus.addListener(jp.omiyalab.trainlighting.vehicle.VehicleDoorEdit::register);
            net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener(jp.omiyalab.trainlighting.vehicle.VehicleSeats::register);
            if (net.neoforged.fml.loading.FMLEnvironment.dist.isClient()) registerDoorHighlight();
        }
        if (mods.isLoaded("armourers_workshop") && mods.isLoaded("drivebysable")) registerDoorCable();
        if (mods.isLoaded("armourers_workshop") && mods.isLoaded("sable_schematic_api")) {
            net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener(
                    jp.omiyalab.trainlighting.assembly.AssemblyRecovery::finish);
            bus.addListener((net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent event) ->
                    event.enqueueWork(jp.omiyalab.trainlighting.assembly.AssemblySkin::register));
            if (net.neoforged.fml.loading.FMLEnvironment.dist.isClient() && mods.isLoaded("simurail_brake_weakener")
                    && mods.isLoaded("reverser_addon") && mods.isLoaded("electroenergetics")) {
                bus.addListener((net.neoforged.fml.event.lifecycle.FMLClientSetupEvent event) ->
                        event.enqueueWork(jp.omiyalab.trainlighting.assembly.AssemblyPanel::register));
            }
        }
    }

    private static void registerDoorCable() {
        moe.plushie.armourers_workshop.core.skin.door.IntegratedDoorEndpoint.connect(
                new jp.omiyalab.trainlighting.compat.VehicleDoorCable());
    }

    private static void registerDoorHighlight() {
        jp.omiyalab.trainlighting.vehicle.SurfaceClient.register();
        var events = net.neoforged.neoforge.common.NeoForge.EVENT_BUS;
        events.addListener(jp.omiyalab.trainlighting.vehicle.VehicleDoorTargets::render);
        events.addListener(jp.omiyalab.trainlighting.vehicle.VehicleDoorClient::highlight);
        events.addListener(net.neoforged.bus.api.EventPriority.LOWEST,jp.omiyalab.trainlighting.vehicle.VehicleDoorClient::use);
    }
}
