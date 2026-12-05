package jp.omiyalab.omiyaaw.skin;

import jp.omiyalab.omiyaaw.animation.ModelPayload;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SkinDocumentTest {
    @Test
    void gzipRoundTrip() throws Exception {
        String json = "{\"meta\":{\"model_format\":\"free\"},\"elements\":[]}";
        byte[] compressed = ModelPayload.compress(json);
        SkinDocument document = new SkinDocument("demo.bbmodel", compressed);
        assertTrue(document.hasModel());
        SkinDocument loaded = SkinDocument.load(document.save());
        assertEquals("demo.bbmodel", loaded.name());
        assertEquals(json, ModelPayload.decompress(loaded.modelData()));
        SkinDocument moved = loaded.withTransform(1, 2, 3, 10, 20, 30, 2, 2, 2);
        SkinDocument reloaded = SkinDocument.load(moved.save());
        assertEquals(1.0F, reloaded.offsetX());
        assertEquals(2.0F, reloaded.scaleY());
    }
}
