package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.shader.model.ViewportData;
import org.soutalab.facet.shader.shaderpack.include.IncludeGraph;
import org.soutalab.facet.shader.shaderpack.option.ShaderPackOptions;

import com.google.common.collect.ImmutableList;

/**
 * The {@code scale.<pass>} values are plain decimal 0..1, like the
 * {@code size.buffer} sibling, but {@code Float.parseFloat} also
 * accepts Java spellings: an {@code f}/{@code d} suffix
 * ({@code scale.composite=0.5f}), a hex float ({@code 0x1.0p-1})
 * and a leading {@code +} ({@code +0.5}) installed as the
 * canonical viewport override instead of refusing log-and-drop
 * like other garbled values. Plain forms keep applying, and
 * NaN/Infinity/negatives still refuse in the unit-range check.
 */
class ShaderPropertiesScaleNumericSpellingContractTest {

    private static ShaderProperties properties(Path tempDir, String contents) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        return new ShaderProperties(contents, new ShaderPackOptions(graph, Map.of()), List.of(), () -> true);
    }

    @Test
    void javaSpellingsStayRefused(@TempDir Path tempDir) {
        for (String value : List.of("0.5f", "0.5d", "0x1.0p-1", "+0.5",
                "0.5 0.25f 0", "0.5 0 0x1.0p-2", "0.5 +0.25 0")) {
            ShaderProperties p = properties(tempDir, "scale.composite=" + value + "\n");
            assertTrue(p.getViewportScaleOverrides().isEmpty(), value);
        }
    }

    @Test
    void plainFormsStillApply(@TempDir Path tempDir) {
        ShaderProperties p = properties(tempDir, "scale.composite=0.5 0.25 .125\n");
        assertEquals(new ViewportData(0.5f, 0.25f, 0.125f),
                p.getViewportScaleOverrides().get("composite"));

        ShaderProperties q = properties(tempDir, "scale.composite=5e-1\n");
        assertEquals(new ViewportData(0.5f, 0.0f, 0.0f),
                q.getViewportScaleOverrides().get("composite"));

        ShaderProperties r = properties(tempDir, "scale.composite=1\n");
        assertEquals(new ViewportData(1.0f, 0.0f, 0.0f),
                r.getViewportScaleOverrides().get("composite"));
    }

    @Test
    void nonFiniteAndNegativeStillRefuse(@TempDir Path tempDir) {
        for (String value : List.of("NaN", "Infinity", "-Infinity", "-0.5", "1.5")) {
            ShaderProperties p = properties(tempDir, "scale.composite=" + value + "\n");
            assertTrue(p.getViewportScaleOverrides().isEmpty(), value);
        }
    }
}
