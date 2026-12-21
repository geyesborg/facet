package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.shader.shaderpack.include.IncludeGraph;
import org.soutalab.facet.shader.shaderpack.option.ShaderPackOptions;

import com.google.common.collect.ImmutableList;

/**
 * The {@code indirect.<pass>} handler parsed its buffer token
 * with plain {@code Integer.parseInt}, so non-canonical
 * spellings ({@code +1}, {@code 01}, {@code -0}, {@code 00})
 * aliased the canonical SSBO index and silently overwrote
 * the genuine indirect entry for that pass depending on
 * order - the alias shape {@code parseBufferObject} already
 * refuses for {@code bufferObject.01/+1/-0}. Only the
 * canonical spelling names a buffer now.
 */
class ShaderPropertiesIndirectBufferIndexAliasContractTest {

    private static ShaderProperties properties(Path tempDir, String contents) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        return new ShaderProperties(contents, new ShaderPackOptions(graph, Map.of()), List.of(), () -> true);
    }

    @Test
    void nonCanonicalBufferSpellingsAreRefused(@TempDir Path tempDir) {
        for (String alias : List.of("+1", "01", "-0", "00", "+0", "08")) {
            ShaderProperties parsed = properties(tempDir,
                    "indirect.composite=" + alias + " 16\n");
            assertFalse(parsed.getIndirectPointers().containsKey("composite"),
                    "indirect.composite=" + alias + " names no buffer");
        }
        ShaderProperties overwritten = properties(tempDir,
                "indirect.composite=1 16\n"
                        + "INDIRECT.composite=+1 32\n");
        assertEquals(1, overwritten.getIndirectPointers().get("composite").buffer(),
                "the genuine entry keeps its buffer");
        assertEquals(16L, overwritten.getIndirectPointers().get("composite").offset(),
                "an any-case alias duplicate does not overwrite the genuine entry");
    }

    @Test
    void canonicalFormsUnchanged(@TempDir Path tempDir) {
        ShaderProperties parsed = properties(tempDir,
                "indirect.composite=0 0\n"
                        + "INDIRECT.composite1=8 16\n"
                        + "indirect.deferred=9 0\n"
                        + "indirect.prepare=2 6\n");
        assertEquals(0, parsed.getIndirectPointers().get("composite").buffer(),
                "canonical 0 still lands");
        assertEquals(8, parsed.getIndirectPointers().get("composite1").buffer(),
                "canonical 8 under an any-case prefix still lands");
        assertEquals(16L, parsed.getIndirectPointers().get("composite1").offset(),
                "the offset is unchanged");
        assertFalse(parsed.getIndirectPointers().containsKey("deferred"),
                "reserved 9 is still refused");
        assertFalse(parsed.getIndirectPointers().containsKey("prepare"),
                "an unaligned offset is still refused");
        assertEquals(List.of(), parsed.getUnknownKeys(),
                "every spelling is claimed, not unknown");
    }
}
