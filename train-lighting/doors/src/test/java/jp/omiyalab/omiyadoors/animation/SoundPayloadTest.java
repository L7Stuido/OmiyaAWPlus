package jp.omiyalab.omiyadoors.animation;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SoundPayloadTest {
    @Test
    void oggMagicRoundTripsAndEmptyMeansVanilla() throws IOException {
        byte[] ogg = "OggS fake vorbis payload".getBytes(StandardCharsets.US_ASCII);
        byte[] compressed = SoundPayload.compress(ogg);
        assertTrue(compressed.length > 0);
        assertArrayEquals(ogg, SoundPayload.decompress(compressed));
        assertTrue(SoundPayload.isValid(compressed));
        assertArrayEquals(new byte[0], SoundPayload.compress(new byte[0]));
        assertTrue(SoundPayload.isValid(new byte[0]));
    }

    @Test
    void nonOggIsRejected() {
        assertThrows(IOException.class, () -> SoundPayload.compress("RIFF".getBytes(StandardCharsets.US_ASCII)));
        assertFalse(SoundPayload.isValid(new byte[]{1, 2, 3}));
        assertFalse(SoundPayload.isOggFile("wav".getBytes(StandardCharsets.US_ASCII)));
    }

    @Test
    void doorSoundNbtRoundTripKeepsCustomPayload() throws IOException {
        byte[] ogg = "OggS door".getBytes(StandardCharsets.US_ASCII);
        DoorSound original = new DoorSound("open.ogg", SoundPayload.compress(ogg), 1.25F, 0.75F);
        DoorSound restored = DoorSound.load(original.save());
        assertEquals(original.name(), restored.name());
        assertArrayEquals(original.data(), restored.data());
        assertEquals(original.volume(), restored.volume());
        assertEquals(original.pitch(), restored.pitch());
        assertTrue(restored.isCustom());
    }

    @Test
    void definitionPersistsOpenAndCloseSounds() throws IOException {
        DoorSound open = new DoorSound("open.ogg", SoundPayload.compress("OggS open".getBytes(StandardCharsets.US_ASCII)), 0.9F, 1.1F);
        DoorSound close = new DoorSound("close.ogg", SoundPayload.compress("OggS close".getBytes(StandardCharsets.US_ASCII)), 0.4F, 0.8F);
        DoorDefinition original = new DoorDefinition("Imported", new byte[0], 40, ActivationMode.BOTH, false,
            BezierCurve.DEFAULT, java.util.List.of(DoorPart.defaultPart()), open, close);
        DoorDefinition restored = DoorDefinition.load(original.save());
        assertEquals(open.name(), restored.openSound().name());
        assertArrayEquals(open.data(), restored.openSound().data());
        assertEquals(open.volume(), restored.openSound().volume());
        assertEquals(open.pitch(), restored.openSound().pitch());
        assertEquals(close.name(), restored.closeSound().name());
        assertArrayEquals(close.data(), restored.closeSound().data());
        assertTrue(restored.validForNetwork());
        assertFalse(Arrays.equals(restored.openSound().data(), restored.closeSound().data()));
    }
}
