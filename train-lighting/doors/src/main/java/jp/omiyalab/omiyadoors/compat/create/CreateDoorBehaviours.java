package jp.omiyalab.omiyadoors.compat.create;

import com.simibubi.create.api.behaviour.interaction.MovingInteractionBehaviour;
import com.simibubi.create.api.behaviour.movement.MovementBehaviour;
import jp.omiyalab.omiyadoors.block.OmiyaDoorContent;

public final class CreateDoorBehaviours {
    private CreateDoorBehaviours() {}

    public static void register() {
        MovementBehaviour.REGISTRY.register(OmiyaDoorContent.CONFIGURABLE_DOOR.get(), new MountedDoorMovement());
        MovingInteractionBehaviour.REGISTRY.register(OmiyaDoorContent.CONFIGURABLE_DOOR.get(), new MountedDoorInteraction());
    }
}
