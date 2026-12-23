package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
 * The {@code bufferObject.<index>} size writes a plain integer, like
 * the {@code size.buffer}/integer-directive siblings, but
 * {@code Integer.parseInt} also accepts a leading {@code +}
 * ({@code +1024}, and {@code +0} removing an earlier canonical entry
 * through the size&lt;1 path) and non-ASCII digits (Arabic-Indic,
 * fullwidth), installing or removing instead of refusing log-and-drop
 * like other garbled sizes. Plain forms keep applying, including the
 * plain {@code 0} disable-remove.
 */
class ShaderPropertiesBufferObjectSizeNumericSpellingContractTest {

    private static ShaderProperties properties(Path tempDir, String contents) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        return new ShaderProperties(contents, new ShaderPackOptions(graph, Map.of()), List.of(), () -> true);
    }

    @Test
    void javaAndUnicodeSpellingsStayRefused(@TempDir Path tempDir) {
        for (String size : List.of("+1024", "١٠٢٤", "１０２４")) {
            ShaderProperties p = properties(tempDir, "bufferObject.0 = " + size + "\n");
            assertTrue(p.getBufferObjects().isEmpty(), size);
        }
    }

    @Test
    void garbledZeroDoesNotRemoveEarlierEntry(@TempDir Path tempDir) {
        for (String size : List.of("+0", "٠", "-٠")) {
            ShaderProperties p = properties(tempDir,
                    "bufferObject.0 = 1024\nBUFFEROBJECT.0 = " + size + "\n");
            assertTrue(p.getBufferObjects().containsKey(0), size);
        }
    }

    @Test
    void plainFormsStillApply(@TempDir Path tempDir) {
        ShaderProperties p = properties(tempDir, """
                bufferObject.0 = 1024
                bufferObject.1 = 01024
                bufferObject.2 = 2048 true 0.5 0.5
                """);
        assertEquals(3, p.getBufferObjects().size());

        ShaderProperties removed = properties(tempDir,
                "bufferObject.0 = 1024\nBUFFEROBJECT.0 = 0\n");
        assertTrue(removed.getBufferObjects().isEmpty(), "plain 0 still disables/removes");
    }
}
