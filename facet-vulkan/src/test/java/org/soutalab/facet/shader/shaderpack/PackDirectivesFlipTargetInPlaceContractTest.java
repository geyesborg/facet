package org.soutalab.facet.shader.shaderpack;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.shader.shaderpack.include.IncludeGraph;
import org.soutalab.facet.shader.shaderpack.option.ShaderPackOptions;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Flip-target canonicalisation parses the buffer index in place and
 * scans the suffix for the canonical spelling instead of cutting out
 * a substring, building {@code prefix + index} to compare against,
 * and allocating the prefix array on every call. The rulings are the
 * copying form's exactly: canonical {@code colortex<i>} and
 * {@code shadowcolor<i>} pass through, the {@code shadowColor<i>}
 * alias canonicalises lowercase, and every non-canonical or
 * out-of-range spelling denotes no target.
 */
class PackDirectivesFlipTargetInPlaceContractTest {

    private static PackDirectives directives(Path tempDir, String properties) throws IOException {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        ShaderProperties parsed = new ShaderProperties(properties,
                new ShaderPackOptions(graph, Map.of()), List.of(), () -> false);
        return new PackDirectives(
                PackRenderTargetDirectives.BASELINE_SUPPORTED_RENDER_TARGETS, parsed);
    }

    @Test
    void canonicalTargetsPassThroughAtRangeEnds(@TempDir Path tempDir) throws IOException {
        PackDirectives directives = directives(tempDir, """
                flip.composite.colortex0 = true
                flip.composite.colortex15 = false
                flip.shadowcomp.shadowcolor0 = false
                flip.shadowcomp.shadowcolor7 = true
                flip.shadowcomp.shadowColor3 = true
                """);

        assertEquals(ImmutableMap.of("colortex0", true, "colortex15", false),
                directives.getExplicitFlips("composite"));
        assertEquals(ImmutableMap.of(
                        "shadowcolor0", false, "shadowcolor7", true, "shadowcolor3", true),
                directives.getExplicitFlips("shadowcomp"),
                "the shadowColor alias still canonicalises to the lowercase name");
    }

    @Test
    void nonCanonicalColortexSpellingsAreDropped(@TempDir Path tempDir) throws IOException {
        PackDirectives directives = directives(tempDir, """
                flip.composite.colortex01 = true
                flip.composite.colortex00 = true
                flip.composite.colortex+1 = true
                flip.composite.colortex-1 = true
                flip.composite.colortex-0 = true
                flip.composite.colortex = true
                flip.composite.colortex1x = true
                flip.composite.colortex2 = false
                """);

        assertEquals(ImmutableMap.of("colortex2", false),
                directives.getExplicitFlips("composite"),
                "leading-zero, signed, empty and trailing-junk suffixes denote no target");
    }

    @Test
    void outOfRangeAndOverflowSpellingsAreDropped(@TempDir Path tempDir) throws IOException {
        PackDirectives directives = directives(tempDir, """
                flip.composite.colortex16 = true
                flip.composite.colortex999 = true
                flip.composite.colortex9999999999 = true
                flip.shadowcomp.shadowcolor8 = true
                flip.shadowcomp.shadowColor8 = true
                flip.shadowcomp.shadowColor01 = true
                flip.shadowcomp.shadowColor+1 = true
                flip.shadowcomp.shadowcolor1 = false
                """);

        assertEquals(ImmutableMap.of(), directives.getExplicitFlips("composite"),
                "colortex16 and beyond, and indices past int range, denote no target");
        assertEquals(ImmutableMap.of("shadowcolor1", false),
                directives.getExplicitFlips("shadowcomp"),
                "shadowcolor8 and beyond denote no target under either spelling");
    }

    @Test
    void unicodeDigitSpellingsAreDropped(@TempDir Path tempDir) throws IOException {
        // Integer.parseInt accepts Unicode decimal digits, so the
        // Arabic-Indic and fullwidth spellings of colortex1 parse to
        // index 1; only the ASCII canonical spelling denotes a target.
        PackDirectives directives = directives(tempDir,
                "flip.composite.colortex\u0661 = true\n"
                        + "flip.composite.colortex\uff11 = true\n"
                        + "flip.composite.colortex1 = false\n");

        assertEquals(ImmutableMap.of("colortex1", false),
                directives.getExplicitFlips("composite"));
    }
}
