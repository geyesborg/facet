package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.shader.model.AlphaTest;
import org.soutalab.facet.shader.model.AlphaTestFunction;
import org.soutalab.facet.shader.shaderpack.include.IncludeGraph;
import org.soutalab.facet.shader.shaderpack.option.ShaderPackOptions;

import com.google.common.collect.ImmutableList;

/**
 * The {@code alphaTest.<pass>} reference is plain decimal, like the
 * {@code scale.}/{@code size.buffer} siblings, but
 * {@code Float.parseFloat} also accepts Java spellings: an
 * {@code f}/{@code d} suffix ({@code GREATER 0.5f}), a hex float
 * ({@code 0x1.0p-1}) and a leading {@code +} ({@code +0.5})
 * installed as the canonical alpha test instead of refusing
 * log-and-drop like other garbled values. Plain forms keep
 * applying, including finite values outside 0..1, and
 * NaN/Infinity still refuse in the finite check.
 */
class ShaderPropertiesAlphaTestNumericSpellingContractTest {

    private static ShaderProperties properties(Path tempDir, String contents) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        return new ShaderProperties(contents, new ShaderPackOptions(graph, Map.of()), List.of(), () -> true);
    }

    @Test
    void javaSpellingsStayRefused(@TempDir Path tempDir) {
        for (String value : List.of("0.5f", "0.5d", "0x1.0p-1", "+0.5")) {
            ShaderProperties p = properties(tempDir, "alphaTest.composite=GREATER " + value + "\n");
            assertTrue(p.getAlphaTestOverrides().isEmpty(), value);
        }
    }

    @Test
    void plainFormsStillApply(@TempDir Path tempDir) {
        ShaderProperties p = properties(tempDir, "alphaTest.composite=GREATER 0.5\n");
        assertEquals(new AlphaTest(AlphaTestFunction.GREATER, 0.5f),
                p.getAlphaTestOverrides().get("composite").getAlphaTest());

        ShaderProperties q = properties(tempDir, "alphaTest.composite=GREATER 5e-1\n");
        assertEquals(new AlphaTest(AlphaTestFunction.GREATER, 0.5f),
                q.getAlphaTestOverrides().get("composite").getAlphaTest());

        ShaderProperties r = properties(tempDir, "alphaTest.composite=GREATER -0.5\n");
        assertEquals(new AlphaTest(AlphaTestFunction.GREATER, -0.5f),
                r.getAlphaTestOverrides().get("composite").getAlphaTest());

        ShaderProperties s = properties(tempDir, "alphaTest.composite=GREATER 1.5\n");
        assertEquals(new AlphaTest(AlphaTestFunction.GREATER, 1.5f),
                s.getAlphaTestOverrides().get("composite").getAlphaTest());
    }

    @Test
    void nonFiniteStillRefuses(@TempDir Path tempDir) {
        for (String value : List.of("NaN", "Infinity", "-Infinity", "1e999")) {
            ShaderProperties p = properties(tempDir, "alphaTest.composite=GREATER " + value + "\n");
            assertTrue(p.getAlphaTestOverrides().isEmpty(), value);
        }
    }
}
