package jp.omiyalab.omiyadoors.network;

import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

public final class DoorNetwork {
    private DoorNetwork() {}

    public static void runClient(String method, Class<?> parameterType, Object argument) {
        try {
            java.lang.reflect.Method handle = Class.forName("jp.omiyalab.omiyadoors.network.DoorNetworkClient")
                .getDeclaredMethod(method, parameterType);
            handle.setAccessible(true);
            handle.invoke(null, argument);
        } catch (ReflectiveOperationException ignored) {
        }
    }

    public static void register(RegisterPayloadHandlersEvent event) {
        // 0.3.8 adds block states and collision edits; clients and server must agree.
        var registrar = event.registrar("2");
        registrar.playToServer(
            UpdateDoorDefinitionPayload.TYPE,
            UpdateDoorDefinitionPayload.STREAM_CODEC,
            UpdateDoorDefinitionPayload::handle
        );
        registrar.playToServer(
            DoorDefinitionChunkPayload.TYPE,
            DoorDefinitionChunkPayload.STREAM_CODEC,
            DoorDefinitionChunkPayload::handle
        );
        registrar.playToClient(
            PlayDoorSoundPayload.TYPE,
            PlayDoorSoundPayload.STREAM_CODEC,
            PlayDoorSoundPayload::handle
        );
        registrar.optional().playToClient(TimedDoorSoundPayload.TYPE, TimedDoorSoundPayload.STREAM_CODEC,
            TimedDoorSoundPayload::handle);
        registrar.playToServer(
            DoorAssetRequestPayload.TYPE,
            DoorAssetRequestPayload.STREAM_CODEC,
            DoorAssetRequestPayload::handle
        );
        registrar.playToClient(
            DoorAssetChunkPayload.TYPE,
            DoorAssetChunkPayload.STREAM_CODEC,
            DoorAssetChunkPayload::handle
        );
    }
}
