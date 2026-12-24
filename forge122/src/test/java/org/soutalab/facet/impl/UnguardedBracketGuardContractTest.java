package org.soutalab.facet.impl;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Issue #1822 seat 34: the per-item timing brackets - {@code entDraw} in
 * {@code RenderGlobalAnchorMixin} (per drawn entity) and both
 * {@code lightCache} seats in {@link FacetLightCache} (per light lookup /
 * per entity) - sit behind the same guard {@code TerrainDrawStage} already
 * uses for its per-section brackets: {@code enabled() ||
 * countsCallsEnabled()}, read once before the entity loop for
 * {@code entDraw} and once per call for {@code lightCache}. With both
 * switches off the bracket open/close are no-ops for these names (neither
 * classifies, neither is gui/screen) yet still paid the identity checks and
 * an {@code enabled()} re-read on every item; with either switch on every
 * bracket must run exactly as before, counts-only included, so the guard
 * must name both switches and wrap both the open and the close.
 * <p>
 * Structural-pin label (AGENTS.md): which call sites carry the guard is a
 * source shape; the brackets themselves only fire inside the game, and the
 * unclassified variant's behaviour is driven directly by
 * {@code UnclassifiedBracketTest}.
 */
class UnguardedBracketGuardContractTest {

    private static String source(String relative) throws IOException {
        Path[] candidates = {
                Paths.get("forge122/" + relative),
                Paths.get(relative),
                Paths.get("../forge122/" + relative),
        };
        for (Path candidate : candidates) {
            if (Files.isRegularFile(candidate)) {
                return Files.readString(candidate).replace("\r\n", "\n");
            }
        }
        return Files.readString(candidates[0]);
    }

    private static int occurrences(String text, String needle) {
        int count = 0;
        for (int at = text.indexOf(needle); at >= 0; at = text.indexOf(needle, at + needle.length())) {
            count++;
        }
        return count;
    }

    @Test
    void bothLightCacheBracketsAreGuardedByBothSwitches() throws IOException {
        String source = source("src/main/java/org/soutalab/facet/impl/FacetLightCache.java");
        assertEquals(2, occurrences(source,
                        "boolean lightCacheBracket = org.soutalab.facet.vulkan.FramePassTimings.enabled()\n"
                                + "                || org.soutalab.facet.vulkan.FramePassTimings.countsCallsEnabled();"),
                "each lightCache seat must read both switches once per call");
        assertEquals(2, occurrences(source,
                        "if (lightCacheBracket) org.soutalab.facet.vulkan.FramePassTimings.beginUnclassified(\"lightCache\");"),
                "both lightCache opens must sit behind the guard");
        assertEquals(2, occurrences(source,
                        "if (lightCacheBracket) org.soutalab.facet.vulkan.FramePassTimings.endUnclassified(\"lightCache\");"),
                "both lightCache closes must sit behind the same guard");
        assertEquals(2, occurrences(source, "FramePassTimings.beginUnclassified(\"lightCache\")"),
                "no unguarded lightCache open may remain");
        assertEquals(2, occurrences(source, "FramePassTimings.endUnclassified(\"lightCache\")"),
                "no unguarded lightCache close may remain");
    }

    @Test
    void entDrawBracketGuardIsHoistedBeforeTheEntityLoop() throws IOException {
        String source = source(
                "src/main/java/org/soutalab/facet/forge/mixin/core/terrain/RenderGlobalAnchorMixin.java");
        assertEquals(1, occurrences(source,
                        "boolean facet$entDrawBracket = org.soutalab.facet.vulkan.FramePassTimings.enabled()\n"
                                + "                || org.soutalab.facet.vulkan.FramePassTimings.countsCallsEnabled();"),
                "the entDraw guard must read both switches");
        assertEquals(1, occurrences(source,
                        "if (facet$entDrawBracket) org.soutalab.facet.vulkan.FramePassTimings.beginUnclassified(\"entDraw\");"),
                "the entDraw open must sit behind the guard");
        assertEquals(1, occurrences(source,
                        "if (facet$entDrawBracket) org.soutalab.facet.vulkan.FramePassTimings.endUnclassified(\"entDraw\");"),
                "the entDraw close must sit behind the same guard");
        assertEquals(1, occurrences(source, "FramePassTimings.beginUnclassified(\"entDraw\")"),
                "no unguarded entDraw open may remain");
        int guard = source.indexOf("boolean facet$entDrawBracket");
        int loop = source.indexOf("for(Entity entity : celeritas$collectedEntities[pass])");
        int open = source.indexOf("beginUnclassified(\"entDraw\")");
        assertTrue(guard >= 0 && loop > guard && open > loop,
                "the guard must be read once before the entity loop, not per entity");
    }
}
