package jp.omiyalab.omiyadoors.animation;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.lang.reflect.Method;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BbModelMeshTest {
    @Test
    void blockbench5GenericGroupsAndMeshFacesParse() throws Exception {
        String json = """
            {
              "meta": {"model_format": "free"},
              "elements": [{
                "name": "panel",
                "uuid": "mesh-1",
                "type": "mesh",
                "origin": [0, 0, 0],
                "vertices": {
                  "v0": [0, 0, 0],
                  "v1": [16, 0, 0],
                  "v2": [16, 16, 0],
                  "v3": [0, 16, 0]
                },
                "faces": {
                  "f0": {
                    "vertices": ["v0", "v1", "v2", "v3"],
                    "uv": {"v0": [0, 0], "v1": [16, 0], "v2": [16, 16], "v3": [0, 16]},
                    "texture": 0
                  }
                }
              }],
              "groups": [{
                "name": "DoorLeaf",
                "uuid": "group-1",
                "origin": [0, 8, 0],
                "rotation": [0, 0, 0],
                "children": []
              }],
              "outliner": [{
                "uuid": "group-1",
                "children": ["mesh-1"]
              }]
            }
            """;
        Class<?> type = Class.forName("jp.omiyalab.omiyadoors.client.model.BbModelDefinition");
        Method parse = type.getMethod("parse", String.class);
        Object model = parse.invoke(null, json);
        Method groupNames = type.getMethod("groupNames");
        @SuppressWarnings("unchecked")
        java.util.List<String> names = (java.util.List<String>) groupNames.invoke(model);
        assertTrue(names.contains("DoorLeaf"));
        Method hasAlias = type.getMethod("hasAlias", String.class);
        assertEquals(Boolean.TRUE, hasAlias.invoke(model, "DoorLeaf"));
        assertEquals(Boolean.TRUE, hasAlias.invoke(model, "mesh-1"));
        JsonObject root = JsonParser.parseString(json).getAsJsonObject();
        assertEquals("free", root.getAsJsonObject("meta").get("model_format").getAsString());
    }
}
