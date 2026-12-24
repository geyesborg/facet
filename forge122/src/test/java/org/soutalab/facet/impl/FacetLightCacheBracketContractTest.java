package org.soutalab.facet.impl;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * Issue #1822 seat 32: both {@code lightCache} timing brackets in
 * {@link FacetLightCache} use the unclassified variants. {@code lightCache}
 * is not a world-section name, so the classifying {@code begin/end} pair paid
 * the classification switch (length-10 branch: {@code armorGlint} /
 * {@code spiderEyes} / {@code beaconBeam} comparisons) on every call, timings
 * on or off. The combined-light funnel already used
 * {@code beginUnclassified/endUnclassified}; the per-entity
 * {@code entityBrightness} seat did not, although {@code Entity.getBrightness}
 * runs per entity per frame. Bracket timing and call-count behaviour are
 * identical between the variants for a name that never classifies (see
 * {@code FramePassTimings.beginUnclassified}), so this pin holds both seats
 * on the unclassified form.
 * <p>
 * Structural-pin label (AGENTS.md): which variant a call site opens is a
 * source shape; the bracket itself only fires inside the game, and the
 * unclassified variant's section behaviour is driven directly by
 * {@code UnclassifiedBracketTest}.
 */
class FacetLightCacheBracketContractTest {

    private static String facetLightCache() throws IOException {
        Path[] candidates = {
                Paths.get("forge122/src/main/java/org/soutalab/facet/impl/FacetLightCache.java"),
                Paths.get("src/main/java/org/soutalab/facet/impl/FacetLightCache.java"),
                Paths.get("../forge122/src/main/java/org/soutalab/facet/impl/FacetLightCache.java"),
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
    void bothLightCacheBracketsAreUnclassified() throws IOException {
        String source = facetLightCache();
        // One pair for the combined-light funnel, one for entityBrightness.
        assertEquals(2, occurrences(source, "FramePassTimings.beginUnclassified(\"lightCache\")"),
                "both lightCache seats must open the unclassified bracket");
        assertEquals(2, occurrences(source, "FramePassTimings.endUnclassified(\"lightCache\")"),
                "both lightCache seats must close the unclassified bracket");
        assertFalse(source.contains("FramePassTimings.begin(\"lightCache\")"),
                "the classifying begin must not return at a lightCache seat");
        assertFalse(source.contains("FramePassTimings.end(\"lightCache\")"),
                "the classifying end must not return at a lightCache seat");
    }
}
