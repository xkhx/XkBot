package top.zoyn.xkbot.bootstrap;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MiniJsonTest {

    @Test
    void parsesPrimitives() {
        assertSame(Boolean.TRUE, MiniJson.parse("true"));
        assertSame(Boolean.FALSE, MiniJson.parse("false"));
        assertNull(MiniJson.parse("null"));
        assertEquals(42L, MiniJson.parse("42"));
        assertEquals(3.5, (double) MiniJson.parse("3.5"));
        assertEquals("hello\n", MiniJson.parse("\"hello\\n\""));
    }

    @Test
    void parsesObjectAndArray() {
        @SuppressWarnings("unchecked")
        final Map<String, Object> root = (Map<String, Object>) MiniJson.parse(
            "{\"a\": 1, \"b\": [\"x\", \"y\"], \"c\": null, \"d\": {\"k\": true}}"
        );
        assertEquals(1L, root.get("a"));
        @SuppressWarnings("unchecked")
        final List<Object> b = (List<Object>) root.get("b");
        assertEquals(List.of("x", "y"), b);
        assertNull(root.get("c"));
        @SuppressWarnings("unchecked")
        final Map<String, Object> d = (Map<String, Object>) root.get("d");
        assertEquals(Boolean.TRUE, d.get("k"));
    }

    @Test
    void rejectsTrailingGarbage() {
        assertThrows(MiniJson.JsonParseException.class, () -> MiniJson.parse("1 garbage"));
    }

    @Test
    void parsesLibsJsonShape() {
        final String json = """
            {
              "schemaVersion": 1,
              "frameworkVersion": "0.1.0",
              "javaTarget": 21,
              "repositories": ["https://example.com/"],
              "dependencies": [
                { "coords": "g:a:1.0", "sha256": "" }
              ],
              "mainClass": "top.zoyn.xkbot.app.BootstrapMain"
            }
            """;
        final LibManifest manifest = LibManifest.fromJson(json);
        assertEquals(1, manifest.schemaVersion());
        assertEquals("0.1.0", manifest.frameworkVersion());
        assertEquals(21, manifest.javaTarget());
        assertEquals(List.of("https://example.com/"), manifest.repositories());
        assertEquals(1, manifest.dependencies().size());
        final LibManifest.Dependency dep = manifest.dependencies().get(0);
        assertEquals("g:a:1.0", dep.coords());
        assertEquals("g/a/1.0/a-1.0.jar", dep.relativePath());
        assertFalse(dep.optional());
        assertTrue(dep.sha256().isEmpty());
    }
}
