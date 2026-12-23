package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.shader.model.AlphaTestOverride;
import org.soutalab.facet.shader.shaderpack.include.IncludeGraph;
import org.soutalab.facet.shader.shaderpack.option.ShaderPackOptions;

import com.google.common.collect.ImmutableList;

/**
 * The pass-directive prefixes in {@code shaders.properties}
 * ({@code alphaTest.}, {@code indirect.}, {@code scale.},
 * {@code flip.} and siblings) are ASCII words recognised in any
 * ASCII case, but the shared handlers matched them with
 * {@code regionMatches(ignoreCase)}, which also folds Unicode
 * case: a long-s {@code alphaTeſt.composite=off} /
 * {@code ſcale.composite} or dotless-i {@code ındirect.compute} /
 * {@code flıp.composite.colortex0} installed as the known
 * directive instead of warning as an unknown key like other
 * mistyped prefixes. ASCII spellings in any case keep applying,
 * and pass names keep their case.
 */
class ShaderPropertiesPassDirectivePrefixUnicodeCaseFoldContractTest {

    private static ShaderProperties properties(Path tempDir, String contents) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        return new ShaderProperties(contents, new ShaderPackOptions(graph, Map.of()), List.of(), () -> true);
    }

    @Test
    void unicodeFoldPrefixesStayUnknown(@TempDir Path tempDir) {
        ShaderProperties p = properties(tempDir,
                "alphaTe\u017ft.composite=off\n"
                        + "\u0131ndirect.compute=0 0\n"
                        + "\u017fcale.composite=0.5\n"
                        + "fl\u0131p.composite.colortex0=false\n");
        assertTrue(p.getAlphaTestOverrides().isEmpty());
        assertTrue(p.getIndirectPointers().isEmpty());
        assertTrue(p.getViewportScaleOverrides().isEmpty());
        assertTrue(p.getExplicitFlips().isEmpty());
        assertEquals(
                List.of("alphaTe\u017ft.composite", "\u0131ndirect.compute",
                        "\u017fcale.composite", "fl\u0131p.composite.colortex0"),
                p.getUnknownKeys());
    }

    @Test
    void asciiPrefixesInAnyCaseStillApply(@TempDir Path tempDir) {
        ShaderProperties p = properties(tempDir, """
                ALPHATEST.composite=off
                INDIRECT.compute=0 0
                SCALE.deferred=0.5
                FLIP.composite.colortex0=false
                """);
        assertEquals(AlphaTestOverride.OFF, p.getAlphaTestOverrides().get("composite"));
        assertEquals(0, p.getIndirectPointers().get("compute").buffer());
        assertEquals(0.5f, p.getViewportScaleOverrides().get("deferred").scale());
        assertEquals(false, p.getExplicitFlips().get("composite").getBoolean("colortex0"));
        assertEquals(List.of(), p.getUnknownKeys());
    }
}
