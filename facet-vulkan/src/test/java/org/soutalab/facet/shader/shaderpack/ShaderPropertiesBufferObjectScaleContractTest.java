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
 * The {@code bufferObject.<index> = <size> true <scaleX> <scaleY>}
 * relative scales were stored from {@code Float.parseFloat} unchecked,
 * so {@code NaN}, {@code Infinity} (including overflow such as
 * {@code 1e999}), negative and zero scales landed in
 * {@link ShaderStorageInfo} and only failed later at allocation. The
 * neighbouring {@code scale.} handler and the custom-image relative
 * dimensions already refuse non-finite or non-positive values
 * log-and-drop; the relative bufferObject form now does the same.
 * Scales above 1 stay accepted, and the absolute and explicit-false
 * forms are unchanged.
 */
class ShaderPropertiesBufferObjectScaleContractTest {

    private static ShaderProperties properties(Path tempDir, String contents) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        return new ShaderProperties(contents, new ShaderPackOptions(graph, Map.of()), List.of(), () -> true);
    }

    @Test
    void validRelativeScalesLand(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir, """
                bufferObject.0 = 8192 true 0.5 0.25
                bufferObject.1 = 4096 true 2 1
                """);

        ShaderStorageInfo half = properties.getBufferObjects().get(0);
        assertNotNull(half);
        assertTrue(half.relative());
        assertEquals(0.5f, half.scaleX());
        assertEquals(0.25f, half.scaleY());

        ShaderStorageInfo aboveOne = properties.getBufferObjects().get(1);
        assertNotNull(aboveOne, "a relative scale above 1 stays accepted");
        assertEquals(2.0f, aboveOne.scaleX());
        assertEquals(List.of(), properties.getUnknownKeys(), "claimed keys must not warn as unknown");
    }

    @Test
    void nonFiniteAndNonPositiveRelativeScalesAreRefused(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir, """
                bufferObject.0 = 4096 true NaN 1
                bufferObject.1 = 4096 true 1 Infinity
                bufferObject.2 = 4096 true -1 1
                bufferObject.3 = 4096 true 1 0
                bufferObject.4 = 4096 true 1e999 1
                bufferObject.5 = 4096 true 0.5 0.5
                """);

        assertEquals(1, properties.getBufferObjects().size(),
                "only the well-formed directive survives: " + properties.getBufferObjects().keySet());
        assertTrue(properties.getBufferObjects().containsKey(5),
                "the well-formed directive after the refused ones still lands");
    }

    @Test
    void absoluteAndExplicitFalseFormsAreUnchanged(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir, """
                bufferObject.0 = 4096
                bufferObject.1 = 1024 false 1.0 1.0
                bufferObject.2 = 4096 true junk 1
                """);

        assertEquals(2, properties.getBufferObjects().size(),
                "absolute forms land, a garbled relative scale still stores nothing: "
                        + properties.getBufferObjects().keySet());
        assertFalse(properties.getBufferObjects().get(0).relative());
        assertFalse(properties.getBufferObjects().get(1).relative());
    }
}
