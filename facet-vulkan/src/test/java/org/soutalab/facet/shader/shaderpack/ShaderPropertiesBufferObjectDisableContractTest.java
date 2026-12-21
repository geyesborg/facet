package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.shader.shaderpack.include.IncludeGraph;
import org.soutalab.facet.shader.shaderpack.option.ShaderPackOptions;

import com.google.common.collect.ImmutableList;

/**
 * A {@code bufferObject.<index>} size below 1 means the pack
 * intends to disable that buffer, but the parser only returned
 * without removing an earlier entry - so an any-case duplicate
 * key ({@code BUFFEROBJECT.0=0} after
 * {@code bufferObject.0=1024}, a distinct Properties key) was
 * silently dropped and the buffer stayed allocated. A
 * size-below-1 directive now removes any earlier entry for
 * that index; positive absolute, relative and explicit-false
 * forms are unchanged.
 */
class ShaderPropertiesBufferObjectDisableContractTest {

    private static ShaderProperties properties(Path tempDir, String contents) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        return new ShaderProperties(contents, new ShaderPackOptions(graph, Map.of()), List.of(), () -> true);
    }

    @Test
    void disableRemovesEarlierEntry(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir,
                "bufferObject.0=1024\n"
                        + "BUFFEROBJECT.0=0\n"
                        + "bufferObject.1=2048\n"
                        + "BufferObject.1=-1\n"
                        + "bufferObject.2=0\n");

        assertFalse(properties.getBufferObjects().containsKey(0),
                "a later any-case disable removes the earlier buffer");
        assertFalse(properties.getBufferObjects().containsKey(1),
                "a negative size disables the earlier buffer too");
        assertFalse(properties.getBufferObjects().containsKey(2),
                "disabling an undeclared buffer stores nothing");
        assertEquals(0, properties.getBufferObjects().size());
        assertEquals(List.of(), properties.getUnknownKeys(), "disable keys are claimed, not unknown");
    }

    @Test
    void positiveFormsStillLandAndReenable(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir,
                "bufferObject.0=0\n"
                        + "BUFFEROBJECT.0=1024\n"
                        + "bufferObject.1=2048 true 0.5 0.5\n"
                        + "bufferObject.2=4096 false 1.0 1.0\n"
                        + "bufferObject.9=1024\n");

        assertTrue(properties.getBufferObjects().containsKey(0),
                "a positive directive after a disable re-enables the buffer");
        assertTrue(properties.getBufferObjects().containsKey(1),
                "the relative form still lands");
        assertTrue(properties.getBufferObjects().containsKey(2),
                "the explicit-false form still lands");
        assertFalse(properties.getBufferObjects().containsKey(9),
                "reserved indexes still store nothing");
        assertEquals(3, properties.getBufferObjects().size());
    }
}
