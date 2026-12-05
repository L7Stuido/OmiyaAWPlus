package jp.omiyalab.omiyaaw.network;

import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

public final class WorkshopNetwork {
    private WorkshopNetwork() {}

    public static void register(RegisterPayloadHandlersEvent event) {
        event.registrar("1").playToServer(
            ImportDocumentPayload.TYPE,
            ImportDocumentPayload.STREAM_CODEC,
            ImportDocumentPayload::handle
        );
    }
}
