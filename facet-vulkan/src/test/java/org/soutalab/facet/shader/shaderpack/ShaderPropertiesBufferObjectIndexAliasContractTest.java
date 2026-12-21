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
 * A non-canonical bufferObject index spelling (bufferObject.01,
 * bufferObject.+1, bufferObject.-0, bufferObject.00) parsed to
 * the canonical index and silently overwrote that buffer's
 * entry depending on file order - the alias shape the
 * per-buffer blend target already refuses for
 * colortex01/colortex+1. Only the canonical spelling now names
 * a buffer; canonical 0-8, the reserved range and the
 * size/scale forms are unchanged.
 */
class ShaderPropertiesBufferObjectIndexAliasContractTest {

    private static ShaderProperties properties(Path tempDir, String contents) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        return new ShaderProperties(contents, new ShaderPackOptions(graph, Map.of()), List.of(), () -> true);
    }

    @Test
    void aliasSpellingsDoNotOverwriteCanonicalBuffers(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir,
                "bufferObject.0=1024\n"
                        + "bufferObject.1=2048\n"
                        + "bufferObject.00=4096\n"
                        + "bufferObject.-0=4096\n"
                        + "bufferObject.01=4096\n"
                        + "bufferObject.+1=4096\n");

        assertEquals(2, properties.getBufferObjects().size(),
                "alias spellings store no extra buffers");
        assertEquals(1024, properties.getBufferObjects().get(0).size(),
                "bufferObject.00/-0 do not overwrite bufferObject.0");
        assertEquals(2048, properties.getBufferObjects().get(1).size(),
                "bufferObject.01/+1 do not overwrite bufferObject.1");
        assertEquals(List.of(), properties.getUnknownKeys(), "refused keys are claimed, not unknown");
    }

    @Test
    void canonicalFormsStillLand(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir,
                "bufferObject.0=1024\n"
                        + "BUFFEROBJECT.8=512 true 0.5 0.5\n");

        assertTrue(properties.getBufferObjects().containsKey(0), "canonical bufferObject.0 lands");
        assertTrue(properties.getBufferObjects().containsKey(8),
                "canonical bufferObject.8 with relative scales and any-case prefix lands");
        assertEquals(512, properties.getBufferObjects().get(8).size());
    }

    @Test
    void reservedAndNonNumericIndexesStillDrop(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir,
                "bufferObject.9=1024\n"
                        + "bufferObject.-1=1024\n"
                        + "bufferObject.foo=1024\n"
                        + "bufferObject.2=1024\n");

        assertEquals(1, properties.getBufferObjects().size(),
                "only the canonical in-range index lands");
        assertFalse(properties.getBufferObjects().containsKey(9), "reserved index still drops");
        assertTrue(properties.getBufferObjects().containsKey(2), "canonical bufferObject.2 lands");
    }
}
