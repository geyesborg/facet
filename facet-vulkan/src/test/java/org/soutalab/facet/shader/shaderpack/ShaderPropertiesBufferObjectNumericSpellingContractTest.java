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
 * relative scales are plain decimal (finite, positive, above 1
 * allowed), like the {@code scale.<pass>} sibling, but
 * {@code Float.parseFloat} also accepts Java spellings: an
 * {@code f}/{@code d} suffix ({@code 0.5f}), a hex float
 * ({@code 0x1.0p-1}) and a leading {@code +} ({@code +0.5})
 * installed the buffer as canonical instead of refusing
 * log-and-drop like other garbled scales - including in the
 * parsed-but-unused explicit-false scales. Plain forms keep
 * applying, and NaN/Infinity/zero/negative still refuse in the
 * existing finite-positive check.
 */
class ShaderPropertiesBufferObjectNumericSpellingContractTest {

    private static ShaderProperties properties(Path tempDir, String contents) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        return new ShaderProperties(contents, new ShaderPackOptions(graph, Map.of()), List.of(), () -> true);
    }

    @Test
    void javaSpellingsStayRefused(@TempDir Path tempDir) {
        for (String value : List.of("4096 true 0.5f 1", "4096 true 1 0.5d",
                "4096 true 0x1.0p-1 1", "4096 true 1 +0.5",
                "4096 false 0.5f 1", "4096 false 1 +1")) {
            ShaderProperties p = properties(tempDir, "bufferObject.0 = " + value + "\n");
            assertTrue(p.getBufferObjects().isEmpty(), value);
        }
    }

    @Test
    void plainFormsStillApply(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir, """
                bufferObject.0 = 8192 true 0.5 .25
                bufferObject.1 = 4096 true 5e-1 1.
                bufferObject.2 = 4096 true 2 1.5
                bufferObject.3 = 1024 false 1.0 1.0
                """);

        assertEquals(4, properties.getBufferObjects().size());
        ShaderStorageInfo half = properties.getBufferObjects().get(0);
        assertNotNull(half);
        assertTrue(half.relative());
        assertEquals(0.5f, half.scaleX());
        assertEquals(0.25f, half.scaleY());
        assertEquals(2.0f, properties.getBufferObjects().get(2).scaleX(),
                "a relative scale above 1 stays accepted");
        assertFalse(properties.getBufferObjects().get(3).relative());
    }

    @Test
    void nonFiniteZeroAndNegativeStillRefuse(@TempDir Path tempDir) {
        for (String value : List.of("4096 true NaN 1", "4096 true 1 Infinity",
                "4096 true -Infinity 1", "4096 true 1e999 1",
                "4096 true 0 1", "4096 true 1 -0.5")) {
            ShaderProperties p = properties(tempDir, "bufferObject.0 = " + value + "\n");
            assertTrue(p.getBufferObjects().isEmpty(), value);
        }
    }
}
