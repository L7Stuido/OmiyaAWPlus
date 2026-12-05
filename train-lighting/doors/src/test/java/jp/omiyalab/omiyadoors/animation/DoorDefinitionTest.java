package jp.omiyalab.omiyadoors.animation;

import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Tests the server-persisted animation definition's safety limits and NBT contract. */
class DoorDefinitionTest {
    @Test
    void constructorSanitizesMetadataDurationAndParentIndexes() {
        String longName = "\u0000" + "x".repeat(140) + "\n";
        List<DoorPart> parts = List.of(
            new DoorPart("first", "root", 0, DoorVec3.ZERO, DoorVec3.ZERO, DoorVec3.ZERO, DoorVec3.ZERO, DoorVec3.ZERO),
            new DoorPart("second", "child", 0, DoorVec3.ZERO, DoorVec3.ZERO, DoorVec3.ZERO, DoorVec3.ZERO, DoorVec3.ZERO),
            new DoorPart("third", "child2", 2, DoorVec3.ZERO, DoorVec3.ZERO, DoorVec3.ZERO, DoorVec3.ZERO, DoorVec3.ZERO)
        );

        DoorDefinition definition = new DoorDefinition(
            longName,
            new byte[]{1, 2, 3},
            -40,
            null,
            true,
            null,
            parts
        );

        assertEquals(128, definition.modelName().length());
        assertEquals(1, definition.durationTicks());
        assertSame(ActivationMode.BOTH, definition.activationMode());
        assertSame(BezierCurve.DEFAULT, definition.curve());
        assertTrue(definition.invertedRedstone());
        assertEquals(-1, definition.parts().get(0).parent(), "a root cannot parent itself");
        assertEquals(0, definition.parts().get(1).parent(), "a part may parent an earlier part");
        assertEquals(-1, definition.parts().get(2).parent(), "a part cannot parent itself");
    }

    @Test
    void partListIsBoundedAndNullEntriesStopFurtherCopying() {
        List<DoorPart> tooMany = new ArrayList<>();
        for (int i = 0; i < DoorDefinition.MAX_PARTS + 8; i++) {
            tooMany.add(new DoorPart("p" + i, "g" + i, -1, DoorVec3.ZERO, DoorVec3.ZERO, DoorVec3.ZERO, DoorVec3.ZERO, DoorVec3.ZERO));
        }
        DoorDefinition bounded = new DoorDefinition("x", null, 20, ActivationMode.REDSTONE, false,
            BezierCurve.DEFAULT, tooMany);
        assertEquals(DoorDefinition.MAX_PARTS, bounded.parts().size());

        List<DoorPart> withNull = new ArrayList<>();
        withNull.add(DoorPart.defaultPart());
        withNull.add(null);
        withNull.add(new DoorPart("must-not-copy", "root", -1, DoorVec3.ZERO, DoorVec3.ZERO, DoorVec3.ZERO, DoorVec3.ZERO, DoorVec3.ZERO));
        DoorDefinition stopped = new DoorDefinition("x", null, 20, ActivationMode.REDSTONE, false,
            BezierCurve.DEFAULT, withNull);
        assertEquals(1, stopped.parts().size());
    }

    @Test
    void saveLoadRoundTripKeepsModelCurvePartsAndActivation() throws IOException {
        byte[] model = ModelPayload.compress("{\"name\":\"door\",\"elements\":[]}");
        DoorPart first = new DoorPart("Panel", "panel", -1,
            new DoorVec3(1, 2, 3), new DoorVec3(0, 0, 0), new DoorVec3(4, 5, 6),
            new DoorVec3(0, 0, 0), new DoorVec3(0, 90, 0));
        DoorPart second = new DoorPart("Leaf", "leaf", 0,
            new DoorVec3(-1, 0, 2), new DoorVec3(1, 2, 3), new DoorVec3(4, 5, 6),
            new DoorVec3(0, 10, 0), new DoorVec3(0, 50, 0));
        BezierCurve curve = new BezierCurve(CurvePreset.CUSTOM, 0.2D, -0.2D, 0.8D, 1.2D);
        DoorDefinition original = new DoorDefinition("Imported", model, 80, ActivationMode.RIGHT_CLICK,
            true, curve, List.of(first, second));

        DoorDefinition restored = DoorDefinition.load(original.save());
        assertEquals(original.modelName(), restored.modelName());
        assertArrayEquals(original.modelData(), restored.modelData());
        assertEquals(original.durationTicks(), restored.durationTicks());
        assertEquals(original.activationMode(), restored.activationMode());
        assertEquals(original.invertedRedstone(), restored.invertedRedstone());
        assertEquals(original.curve(), restored.curve());
        assertEquals(original.parts().size(), restored.parts().size());
        for (int i = 0; i < original.parts().size(); i++) {
            assertEquals(original.parts().get(i), restored.parts().get(i));
        }
        assertTrue(restored.hasImportedModel());
        assertTrue(restored.validForNetwork());
        assertEquals(2, restored.parts().get(0).keys().size());
    }

    @Test
    void extraKeyframesAndKeyframeSoundsRoundTrip() {
        DoorSound cue = new DoorSound("mid.ogg", new byte[0], 0.5F, 1.2F);
        DoorPart part = new DoorPart("Panel", "panel", -1, DoorVec3.ZERO, List.of(
            DoorKeyframe.start(DoorVec3.ZERO, DoorVec3.ZERO, new BezierCurve(CurvePreset.LINEAR, 0, 0, 1, 1)),
            new DoorKeyframe(0.4F, new DoorVec3(8, 0, 0), new DoorVec3(0, 20, 0),
                new BezierCurve(CurvePreset.EASE_OUT, 0, 0, 1, 1), cue),
            DoorKeyframe.end(new DoorVec3(16, 0, 0), new DoorVec3(0, 90, 0))
        ), "", new byte[0]);
        DoorDefinition restored = DoorDefinition.load(new DoorDefinition("Imported", new byte[0], 40,
            ActivationMode.BOTH, false, BezierCurve.DEFAULT, List.of(part)).save());
        assertEquals(3, restored.parts().getFirst().keys().size());
        DoorKeyframe mid = restored.parts().getFirst().keys().get(1);
        assertEquals(0.4F, mid.at(), 1.0e-4F);
        assertEquals(8.0F, mid.position().x(), 1.0e-4F);
        assertFalse(mid.sound().isSilent());
        assertEquals("mid.ogg", mid.sound().name());
    }

    @Test
    void modelBytesAndListsAreDefensivelyCopied() throws IOException {
        byte[] source = ModelPayload.compress("{\"ok\":true}");
        DoorDefinition definition = new DoorDefinition("x", source, 20, ActivationMode.BOTH, false,
            BezierCurve.DEFAULT, List.of(DoorPart.defaultPart()));
        source[0] ^= 0x7f;
        assertFalse(Arrays.equals(source, definition.modelData()));

        byte[] returned = definition.modelData();
        returned[0] ^= 0x7f;
        assertFalse(Arrays.equals(returned, definition.modelData()));
        assertNotSame(definition.parts(), List.of(DoorPart.defaultPart()));
        assertThrows(UnsupportedOperationException.class,
            () -> definition.parts().add(DoorPart.defaultPart()));
        assertTrue(definition.parts().get(0).name().equals("Door"));
    }

    @Test
    void loadingInvalidModelPayloadDropsItInsteadOfSendingBadData() {
        CompoundTag tag = DoorDefinition.DEFAULT.save();
        tag.putByteArray("ModelData", new byte[]{0x01, 0x02, 0x03});

        DoorDefinition loaded = DoorDefinition.load(tag);
        assertEquals(0, loaded.modelData().length);
        assertTrue(loaded.validForNetwork(), "empty model means the built-in model is used");
    }

    @Test
    void compactSaveOmitsBytesAndHydratesFromHashLookup() throws IOException {
        byte[] model = ModelPayload.compress("{\"name\":\"door\",\"elements\":[]}");
        DoorDefinition original = new DoorDefinition("Imported", model, 20, ActivationMode.BOTH, false,
            BezierCurve.DEFAULT, List.of(DoorPart.defaultPart()));
        CompoundTag compact = original.saveCompact();
        assertFalse(compact.contains("ModelData"));
        assertEquals(ContentHash.of(model), compact.getString("ModelHash"));

        DoorDefinition hashed = DoorDefinition.load(compact);
        assertEquals(0, hashed.modelData().length);
        assertEquals(ContentHash.of(model), hashed.modelHash());

        DoorDefinition hydrated = DoorAssets.hydrate(hashed, hash -> model);
        assertArrayEquals(model, hydrated.modelData());
        assertTrue(DoorAssets.missing(hashed, hash -> model).isEmpty());
        assertEquals(1, DoorAssets.missing(hashed, hash -> null).size());
        assertTrue(hashed.hasImportedModel());
        assertNotSame(DoorDefinition.DEFAULT, hashed);
        assertEquals("Imported", hashed.modelName());
    }
}
