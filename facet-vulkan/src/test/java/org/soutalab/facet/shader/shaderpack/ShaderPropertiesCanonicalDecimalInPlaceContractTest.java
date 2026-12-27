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
 * The three canonical-spelling alias guards (indirect buffer,
 * indirect offset, bufferObject index) each materialised the
 * {@code Integer}/{@code Long.toString} copy of the parsed value
 * per directive just to compare the token against it. The
 * spelling is now checked in place; every ruling is the one the
 * printed-copy comparison made, Unicode digits included
 * ({@code parseInt}/{@code parseLong} accept them, the canonical
 * spelling never carries them).
 */
class ShaderPropertiesCanonicalDecimalInPlaceContractTest {

    private static ShaderProperties properties(Path tempDir, String contents) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        return new ShaderProperties(contents, new ShaderPackOptions(graph, Map.of()), List.of(), () -> true);
    }

    @Test
    void aliasSpellingsStillRefusedAtAllThreeGuards(@TempDir Path tempDir) {
        for (String alias : List.of("+1", "01", "-0", "00", "\u0661", "\uff11")) {
            ShaderProperties indirectBuffer = properties(tempDir,
                    "indirect.composite=" + alias + " 16\n");
            assertFalse(indirectBuffer.getIndirectPointers().containsKey("composite"),
                    "indirect buffer " + alias + " names no buffer");

            ShaderProperties bufferObject = properties(tempDir,
                    "bufferObject." + alias + "=1024\n");
            assertTrue(bufferObject.getBufferObjects().isEmpty(),
                    "bufferObject." + alias + " names no buffer");
        }
        for (String alias : List.of("+16", "016", "-0", "00", "\u0661\u0666", "\uff11\uff16")) {
            ShaderProperties indirectOffset = properties(tempDir,
                    "indirect.composite=1 " + alias + "\n");
            assertFalse(indirectOffset.getIndirectPointers().containsKey("composite"),
                    "indirect offset " + alias + " names no offset");
        }

        // Any-case prefix: an exact duplicate key would collapse in
        // Properties before the handler ever saw the genuine entry.
        ShaderProperties overwritten = properties(tempDir,
                "bufferObject.1=2048\n"
                        + "bufferObject.\u0661=4096\n"
                        + "indirect.composite=1 16\n"
                        + "INDIRECT.composite=1 \u0663\u0662\n");
        assertEquals(2048, overwritten.getBufferObjects().get(1).size(),
                "a Unicode-digit alias does not overwrite the genuine buffer");
        assertEquals(16L, overwritten.getIndirectPointers().get("composite").offset(),
                "a Unicode-digit alias does not overwrite the genuine offset");
    }

    @Test
    void canonicalFormsAndNeighbourRefusalsUnchanged(@TempDir Path tempDir) {
        ShaderProperties parsed = properties(tempDir,
                "bufferObject.0=1024\n"
                        + "bufferObject.8=512\n"
                        + "bufferObject.9=1024\n"
                        + "bufferObject.-1=1024\n"
                        + "indirect.composite=0 0\n"
                        + "indirect.composite1=8 16\n"
                        + "indirect.deferred=9 0\n"
                        + "indirect.prepare=2 6\n"
                        + "indirect.shadow=2 -16\n"
                        + "indirect.gbuffers=2 9223372036854775804\n");
        assertEquals(2, parsed.getBufferObjects().size(),
                "canonical 0 and 8 land; reserved 9 and negative -1 still drop");
        assertEquals(0L, parsed.getIndirectPointers().get("composite").offset(),
                "canonical 0 0 still lands");
        assertEquals(16L, parsed.getIndirectPointers().get("composite1").offset(),
                "canonical 8 16 still lands");
        assertFalse(parsed.getIndirectPointers().containsKey("deferred"),
                "reserved buffer 9 is still refused");
        assertFalse(parsed.getIndirectPointers().containsKey("prepare"),
                "an unaligned offset is still refused");
        assertFalse(parsed.getIndirectPointers().containsKey("shadow"),
                "a negative offset is still refused");
        assertEquals(9223372036854775804L,
                parsed.getIndirectPointers().get("gbuffers").offset(),
                "a canonical long offset near the limit still lands");
        assertEquals(List.of(), parsed.getUnknownKeys(),
                "every spelling is claimed, not unknown");
    }
}
