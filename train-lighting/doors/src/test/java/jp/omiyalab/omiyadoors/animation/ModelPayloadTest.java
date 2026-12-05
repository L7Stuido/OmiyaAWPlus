package jp.omiyalab.omiyadoors.animation;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.zip.GZIPOutputStream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Size, JSON-shape, and decompression-bomb tests for .bbmodel transport. */
class ModelPayloadTest {
    @Test
    void validBbmodelJsonRoundTripsAndEmptyPayloadMeansBuiltInModel() throws IOException {
        String json = "{\"meta\":{\"format_version\":\"4.9\"},\"elements\":[]}";
        byte[] compressed = ModelPayload.compress(json);

        assertTrue(compressed.length > 0);
        assertEquals(json, ModelPayload.decompress(compressed));
        assertTrue(ModelPayload.isValid(compressed));
        assertArrayEquals(new byte[0], ModelPayload.compress(null));
        assertEquals("", ModelPayload.decompress(new byte[0]));
        assertTrue(ModelPayload.isValid(new byte[0]));
    }

    @Test
    void malformedOrNonObjectJsonIsRejected() {
        assertThrows(IOException.class, () -> ModelPayload.compress("not-json"));
        assertThrows(IOException.class, () -> ModelPayload.compress("[]"));
        assertThrows(IOException.class, () -> ModelPayload.compress("{broken"));
        assertFalse(ModelPayload.isValid(new byte[]{0x01, 0x02, 0x03}));
    }

    @Test
    void rawJsonLimitIsInclusiveAndOneByteOverIsRejected() throws IOException {
        String atLimit = "{" + " ".repeat(ModelPayload.MAX_JSON_BYTES - 2) + "}";
        assertEquals(ModelPayload.MAX_JSON_BYTES, atLimit.getBytes(StandardCharsets.UTF_8).length);
        byte[] compressed = ModelPayload.compress(atLimit);
        assertEquals(atLimit, ModelPayload.decompress(compressed));

        String overLimit = "{" + " ".repeat(ModelPayload.MAX_JSON_BYTES - 1) + "}";
        assertEquals(ModelPayload.MAX_JSON_BYTES + 1, overLimit.getBytes(StandardCharsets.UTF_8).length);
        assertThrows(IOException.class, () -> ModelPayload.compress(overLimit));
    }

    @Test
    void compressedInputLimitIsEnforcedBeforeGzipParsing() {
        byte[] oversized = new byte[ModelPayload.MAX_COMPRESSED_BYTES + 1];
        assertThrows(IOException.class, () -> ModelPayload.decompress(oversized));
        assertFalse(ModelPayload.isValid(oversized));
    }

    @Test
    void decompressionExpansionLimitStopsZipBombs() throws IOException {
        byte[] expanded = new byte[ModelPayload.MAX_JSON_BYTES + 1];
        Arrays.fill(expanded, (byte) ' ');
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (GZIPOutputStream gzip = new GZIPOutputStream(bytes)) {
            gzip.write(expanded);
        }

        assertThrows(IOException.class, () -> ModelPayload.decompress(bytes.toByteArray()));
        assertFalse(ModelPayload.isValid(bytes.toByteArray()));
    }
}
