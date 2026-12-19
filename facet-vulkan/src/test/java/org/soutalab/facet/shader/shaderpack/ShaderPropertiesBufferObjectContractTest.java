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
 * The {@code bufferObject.*} tail: only {@code <size>} and
 * {@code <size> true/false <scaleX> <scaleY>} land. A negative index,
 * the Iris initialization-file form ({@code <size> <path>}, not loaded
 * yet), the documented-but-wrong {@code relative} keyword form, and any
 * other unknown trailing tokens are log-and-refused instead of silently
 * creating a zero-filled absolute buffer.
 */
class ShaderPropertiesBufferObjectContractTest {

    private static ShaderProperties properties(Path tempDir, String contents) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        return new ShaderProperties(contents, new ShaderPackOptions(graph, Map.of()), List.of(), () -> true);
    }

    @Test
    void validAbsoluteAndRelativeFormsLand(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir, """
                bufferObject.0 = 4096
                bufferObject.1 = 8192 true 0.5 0.25
                bufferObject.2 = 1024 false 1.0 1.0
                bufferObject.8 = 2048
                bufferObject.3 = 0
                """);

        assertEquals(4, properties.getBufferObjects().size(),
                "size < 1 stays the disable form: " + properties.getBufferObjects().keySet());
        ShaderStorageInfo absolute = properties.getBufferObjects().get(0);
        assertNotNull(absolute);
        assertEquals(4096, absolute.size());
        assertFalse(absolute.relative());

        ShaderStorageInfo relative = properties.getBufferObjects().get(1);
        assertNotNull(relative);
        assertEquals(8192, relative.size());
        assertTrue(relative.relative());
        assertEquals(0.5f, relative.scaleX());
        assertEquals(0.25f, relative.scaleY());

        ShaderStorageInfo explicitAbsolute = properties.getBufferObjects().get(2);
        assertNotNull(explicitAbsolute);
        assertFalse(explicitAbsolute.relative());
        assertNotNull(properties.getBufferObjects().get(8), "index 8 is the last valid SSBO");
    }

    @Test
    void negativeIndexAndUnknownTailsAreRefused(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir, """
                bufferObject.-1 = 4096
                bufferObject.9 = 4096
                bufferObject.0 = 4096 data/init.bin
                bufferObject.1 = 4096 relative 0.5 0.5
                bufferObject.2 = 4096 true 0.5
                bufferObject.3 = 4096 true 0.5 0.5 junk
                bufferObject.4 = 4096 junk
                bufferObject.5 = 4096 false junk junk
                bufferObject.6 = 4096
                """);

        assertEquals(1, properties.getBufferObjects().size(),
                "only the well-formed directive survives: " + properties.getBufferObjects().keySet());
        assertTrue(properties.getBufferObjects().containsKey(6),
                "the well-formed directive after the refused ones still lands");
    }
}
