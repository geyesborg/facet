package org.soutalab.facet.shader.shaderpack;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.simple.SimpleLogger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.shader.ShaderLogger;
import org.soutalab.facet.shader.shaderpack.include.IncludeGraph;
import org.soutalab.facet.shader.shaderpack.option.ShaderPackOptions;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The flip-directive name contract (ledger R-200, hunt C4-05 flips part):
 * {@code flip.<pass>.<buffer>} directives keep the buffer's own namespace
 * end to end. Legacy names resolve to their colortex target, colortex and
 * shadowcolor names pass through unchanged, and a name that denotes no
 * render target is dropped. The previous index-keyed form dropped every
 * {@code shadowcolor} flip as "unknown" - and, had it parsed, would have
 * applied it to the colour target of the same index.
 */
class PackFlipDirectivesContractTest {

    private static PackDirectives directives(Path tempDir, String properties) throws IOException {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        ShaderProperties parsed = new ShaderProperties(properties,
                new ShaderPackOptions(graph, Map.of()), List.of(), () -> false);
        return new PackDirectives(
                PackRenderTargetDirectives.BASELINE_SUPPORTED_RENDER_TARGETS, parsed);
    }

    @Test
    void shadowcolorFlipsKeepTheirNamespace(@TempDir Path tempDir) throws IOException {
        PackDirectives directives = directives(tempDir, """
                flip.shadowcomp.shadowcolor0 = true
                flip.shadowcomp.shadowcolor1 = false
                """);

        assertEquals(ImmutableMap.of("shadowcolor0", true, "shadowcolor1", false),
                directives.getExplicitFlips("shadowcomp"),
                "shadow flips stay in the shadow namespace instead of being dropped "
                        + "or folded onto colortex of the same index");
    }

    @Test
    void legacyNamesResolveToTheirColortexTarget(@TempDir Path tempDir) throws IOException {
        PackDirectives directives = directives(tempDir, """
                flip.composite.gcolor = false
                flip.composite.gaux2 = true
                flip.composite.colortex3 = true
                flip.composite.notabuffer = true
                """);

        assertEquals(ImmutableMap.of("colortex0", false, "colortex3", true, "colortex5", true),
                directives.getExplicitFlips("composite"),
                "legacy names resolve to colortex indices (gcolor=0, gaux2=5), "
                        + "colortex names pass through, unknown names are dropped");
    }

    @Test
    void legacyAndModernSpellingsOfOneTargetDedupe(@TempDir Path tempDir) throws IOException {
        PackDirectives directives = directives(tempDir, """
                flip.composite.gcolor = true
                flip.composite.colortex0 = true
                flip.composite.gaux2 = false
                flip.composite.colortex5 = false
                """);

        assertEquals(ImmutableMap.of("colortex0", true, "colortex5", false),
                directives.getExplicitFlips("composite"),
                "agreeing legacy+modern spellings of one target collapse to "
                        + "one entry instead of throwing on the duplicate key");
    }

    @Test
    void legacySpellingWinsOnConflictingAlias(@TempDir Path tempDir) throws IOException {
        PackDirectives directives = directives(tempDir, """
                flip.composite.gcolor = false
                flip.composite.colortex0 = true
                flip.composite.colortex5 = true
                flip.composite.gaux2 = false
                """);

        assertEquals(ImmutableMap.of("colortex0", false, "colortex5", false),
                directives.getExplicitFlips("composite"),
                "conflicting legacy+modern spellings resolve to the legacy "
                        + "value regardless of declaration order, matching "
                        + "texture-scale and render-target precedence");
    }

    @Test
    void passesWithoutDirectivesHaveNoFlips(@TempDir Path tempDir) throws IOException {
        PackDirectives directives = directives(tempDir, """
                flip.composite.colortex0 = true
                """);

        assertEquals(ImmutableMap.of(), directives.getExplicitFlips("deferred"));
    }

    @Test
    void nonCanonicalFlipTargetsAreDroppedAsUnknown(@TempDir Path tempDir) throws IOException {
        PackDirectives directives = directives(tempDir, """
                flip.composite.colortex01 = true
                flip.composite.colortex+1 = true
                flip.composite.colortex-1 = true
                flip.composite.colortex999 = true
                flip.composite.colortex15 = true
                flip.shadowcomp.shadowcolor01 = true
                flip.shadowcomp.shadowcolor-1 = true
                flip.shadowcomp.shadowcolor8 = true
                flip.shadowcomp.shadowcolor99 = true
                flip.shadowcomp.shadowcolor7 = true
                flip.shadowcomp.shadowcolor1 = false
                """);

        assertEquals(ImmutableMap.of("colortex15", true),
                directives.getExplicitFlips("composite"),
                "leading-zero, signed and out-of-range colortex spellings denote "
                        + "no target and are dropped instead of stored verbatim "
                        + "where no lookup ever matches them");
        assertEquals(ImmutableMap.of("shadowcolor7", true, "shadowcolor1", false),
                directives.getExplicitFlips("shadowcomp"),
                "the canonical-spelling rule applies to shadowcolor too, and"
                        + " shadowcolor8 and beyond denote no target (only"
                        + " shadowcolor0..7 exist) instead of being stored"
                        + " verbatim where no lookup ever matches them");
    }

    @Test
    void unknownFlipBufferWarnsOncePerPassAndBuffer(@TempDir Path tempDir) throws IOException {
        PackDirectives directives = directives(tempDir, """
                flip.shadowcomp.shadowcolor8 = true
                flip.composite.shadowcolor8 = true
                flip.shadowcomp.shadowcolor7 = true
                """);

        // getExplicitFlips runs per program source and per compile; the
        // unknown-buffer warning must not repeat on every lookup.
        String warnings = captureWarnings(() -> {
            for (int i = 0; i < 3; i++) {
                assertEquals(ImmutableMap.of("shadowcolor7", true),
                        directives.getExplicitFlips("shadowcomp"));
            }
            assertEquals(ImmutableMap.of(), directives.getExplicitFlips("composite"));
            assertEquals(ImmutableMap.of(), directives.getExplicitFlips("composite"));
        });
        assertEquals(1, occurrences(warnings,
                        "Unknown buffer with ID shadowcolor8 specified in flip directive for pass shadowcomp"),
                "one warning per pass+buffer, not one per lookup");
        assertEquals(1, occurrences(warnings,
                        "Unknown buffer with ID shadowcolor8 specified in flip directive for pass composite"),
                "a different pass naming the same unknown buffer still owes its warning");
    }

    private static String captureWarnings(Runnable action) {
        assertTrue(ShaderLogger.LOGGER instanceof SimpleLogger,
                "test classpath is log4j-api only, so the shader logger is a SimpleLogger");
        SimpleLogger logger = (SimpleLogger) ShaderLogger.LOGGER;
        ByteArrayOutputStream captured = new ByteArrayOutputStream();
        Level originalLevel = logger.getLevel();
        logger.setStream(new PrintStream(captured, true, StandardCharsets.UTF_8));
        logger.setLevel(Level.WARN);
        try {
            action.run();
        } finally {
            logger.setLevel(originalLevel);
            logger.setStream(System.err);
        }
        return captured.toString(StandardCharsets.UTF_8);
    }

    private static int occurrences(String text, String needle) {
        int count = 0;
        for (int index = text.indexOf(needle); index >= 0; index = text.indexOf(needle, index + 1)) {
            count++;
        }
        return count;
    }
}
