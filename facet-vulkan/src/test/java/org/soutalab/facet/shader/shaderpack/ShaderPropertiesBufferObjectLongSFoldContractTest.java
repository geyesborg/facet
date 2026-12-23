package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.shader.model.ShaderStorageInfo;
import org.soutalab.facet.shader.shaderpack.include.IncludeGraph;
import org.soutalab.facet.shader.shaderpack.option.ShaderPackOptions;

import com.google.common.collect.ImmutableList;

/**
 * The {@code bufferObject.*} relative flag was compared with
 * {@code "false".equalsIgnoreCase(...)}, which also folds long-s
 * (U+017F) to s, so a long-s spelling of {@code false} installed an
 * absolute buffer instead of dropping as an unsupported value like
 * any other mistyped flag. Only ASCII case folds now; plain and
 * uppercase ASCII {@code true}/{@code false} still apply and typo
 * flags are unchanged.
 */
class ShaderPropertiesBufferObjectLongSFoldContractTest {

    private static ShaderProperties properties(Path tempDir, String contents) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        return new ShaderProperties(contents, new ShaderPackOptions(graph, Map.of()), List.of(), () -> true);
    }

    @Test
    void longSFalseDoesNotInstall(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir,
                "bufferObject.0 = 1024 fal\u017fe 1.0 1.0\n");
        assertEquals(0, properties.getBufferObjects().size(),
                "long-s false stores nothing: " + properties.getBufferObjects().keySet());
        assertEquals(List.of(), properties.getUnknownKeys(), "claimed key must not warn as unknown");
    }

    @Test
    void canonicalFormsUnchanged(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir, """
                bufferObject.0 = 1024 false 1.0 1.0
                bufferObject.1 = 8192 TRUE 0.5 0.25
                bufferObject.2 = 2048 False 1.0 1.0
                bufferObject.3 = 4096 junk 1.0 1.0
                """);

        assertEquals(3, properties.getBufferObjects().size(),
                "only the ASCII-flag directives land: " + properties.getBufferObjects().keySet());
        ShaderStorageInfo absolute = properties.getBufferObjects().get(0);
        assertNotNull(absolute);
        assertFalse(absolute.relative());
        ShaderStorageInfo relative = properties.getBufferObjects().get(1);
        assertNotNull(relative);
        assertTrue(relative.relative());
        assertEquals(0.5f, relative.scaleX());
        assertNotNull(properties.getBufferObjects().get(2));
        assertEquals(List.of(), properties.getUnknownKeys(), "claimed keys must not warn as unknown");
    }
}
