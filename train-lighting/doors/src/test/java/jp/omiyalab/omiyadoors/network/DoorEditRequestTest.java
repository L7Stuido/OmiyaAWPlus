package jp.omiyalab.omiyadoors.network;

import jp.omiyalab.omiyadoors.animation.DoorDefinition;
import jp.omiyalab.omiyadoors.block.CollisionSide;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class DoorEditRequestTest {
    @Test
    void anOldOrModelOnlySubmissionCannotResetAnotherPlayersSideChange() {
        assertEquals(CollisionSide.SOUTH, DoorEditRequest.requestedSide(DoorDefinition.DEFAULT.save(), CollisionSide.SOUTH));
        CompoundTag modelOnly = DoorEditRequest.encode(DoorDefinition.DEFAULT, CollisionSide.NORTH, CollisionSide.NORTH);
        assertFalse(modelOnly.contains("CollisionEdit"));
        assertEquals(CollisionSide.WEST, DoorEditRequest.requestedSide(modelOnly, CollisionSide.WEST));
    }

    @Test
    void staleSideEditsAreRejectedInsteadOfOverwritingAnotherPlayer() {
        CompoundTag edit = DoorEditRequest.encode(DoorDefinition.DEFAULT, CollisionSide.LEGACY, CollisionSide.EAST);
        assertThrows(IllegalStateException.class, () -> DoorEditRequest.requestedSide(edit, CollisionSide.SOUTH));
        assertEquals(CollisionSide.EAST, DoorEditRequest.requestedSide(edit, CollisionSide.LEGACY));
    }

    @Test
    void unknownAndMalformedSidesAreRejected() {
        CompoundTag edit = DoorEditRequest.encode(DoorDefinition.DEFAULT, CollisionSide.LEGACY, CollisionSide.EAST);
        edit.getCompound("CollisionEdit").putString("Side", "up");
        assertThrows(IllegalArgumentException.class, () -> DoorEditRequest.requestedSide(edit, CollisionSide.LEGACY));
        edit.putString("CollisionEdit", "north");
        assertThrows(IllegalArgumentException.class, () -> DoorEditRequest.requestedSide(edit, CollisionSide.LEGACY));
        edit.put("CollisionEdit", new CompoundTag());
        assertThrows(IllegalArgumentException.class, () -> DoorEditRequest.requestedSide(edit, CollisionSide.LEGACY));
    }

    @Test
    void uploadCompressionPreservesSideEditAndDoorDefinition() throws Exception {
        CompoundTag edit = DoorEditRequest.encode(DoorDefinition.DEFAULT, CollisionSide.WEST, CollisionSide.LEGACY);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        NbtIo.writeCompressed(edit, bytes);
        CompoundTag received = NbtIo.readCompressed(new ByteArrayInputStream(bytes.toByteArray()), NbtAccounter.unlimitedHeap());
        assertEquals(CollisionSide.LEGACY, DoorEditRequest.requestedSide(received, CollisionSide.WEST));
        assertEquals(DoorDefinition.DEFAULT.save(), DoorDefinition.load(received).save());
        // The transient compare-and-set request is not part of the persisted animation or asset cache.
        assertFalse(DoorDefinition.load(received).saveCompact().contains("CollisionEdit"));
    }
}
