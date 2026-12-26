package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * {@link CtmRule.HeightRange} documents {@code min <= max}, and the
 * {@code heights=} parser files a reversed token ({@code 16-0}) as
 * the range it names. A directly built inverted range kept the pair
 * as handed in, so it broke that invariant and matched no height,
 * while the same range from a pack matched 0..16. The ends are now
 * canonicalised in the compact constructor, so every construction
 * route files the same range. The legacy {@code minHeight}/
 * {@code maxHeight} pair is a separate, deliberately never-matching
 * reversed spelling and is unchanged.
 */
class CtmHeightRangeCanonicalContractTest {

    @Test
    void directlyBuiltInvertedRangeFilesCanonicalEnds() {
        CtmRule.HeightRange range = new CtmRule.HeightRange(16, 0);
        assertEquals(0, range.min());
        assertEquals(16, range.max());
        assertEquals(new CtmRule.HeightRange(0, 16), range);
    }

    @Test
    void invertedRangeMatchesTheHeightsItNames() {
        CtmRule rule = CtmRule.parse(McPatcherProperties.parse(
                "method=fixed\ntiles=a\nheights=16-0\n"), "test");
        assertEquals(List.of(new CtmRule.HeightRange(0, 16)), rule.heights(),
                "a reversed heights= token still files the range it names");
        for (int y : new int[] {0, 8, 16}) {
            assertTrue(rule.heightMatches(y), "y=" + y);
        }
        assertFalse(rule.heightMatches(-1));
        assertFalse(rule.heightMatches(17));
    }

    @Test
    void orderedAndSingleHeightRangesAreUnchanged() {
        assertEquals(new CtmRule.HeightRange(-64, -1), new CtmRule.HeightRange(-64, -1));
        assertEquals(new CtmRule.HeightRange(64, 64), new CtmRule.HeightRange(64, 64));
        CtmRule rule = CtmRule.parse(McPatcherProperties.parse(
                "method=fixed\ntiles=a\nheights=(-64)-(-1) 64\n"), "test");
        assertEquals(List.of(new CtmRule.HeightRange(-64, -1),
                new CtmRule.HeightRange(64, 64)), rule.heights());
        assertTrue(rule.heightMatches(-64));
        assertTrue(rule.heightMatches(64));
        assertFalse(rule.heightMatches(0));
    }
}
