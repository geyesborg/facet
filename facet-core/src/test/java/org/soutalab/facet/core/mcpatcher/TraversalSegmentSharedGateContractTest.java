package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * Second-round perf seat 131 under #1822: the two private
 * {@code hasTraversalSegment} copies ({@link CustomColors} palette
 * paths, {@link TileRef} tile slots) become the one shared
 * {@link TraversalSegment} helper, gated on the intrinsic
 * {@code indexOf("..")} so an ordinary declared path with no
 * {@code ..} never walks the scalar segment scan at pack load. A
 * first {@code ..} that is a whole segment answers at once; a first
 * {@code ..} inside a longer segment resumes the segment scan after
 * that segment, so a later real {@code ..} still refuses and
 * near-miss-dense paths keep the old scan cost. Behaviour pins
 * beyond {@link TraversalSegmentScanContractTest}: only a segment
 * that is exactly {@code ..} between {@code /} or {@code \}
 * separators (or the ends) traverses.
 */
class TraversalSegmentSharedGateContractTest {

    private static final String[] TRAVERSING = {
            "..", "../x.png", "a/../x.png", "a/..", "a//../x.png",
            "..\\x.png", "a\\..\\x.png", "a\\..", "a/..\\x.png", "a\\../x.png",
            // Later real segment after a near-miss first "..": the
            // resumed scan must still find it.
            "..a/../x.png", "a../..", "..../..", "..a/..b/../x.png",
            ".../../x.png", "a/..hidden/../x.png",
    };

    private static final String[] ORDINARY = {
            "", ".", "x.png", "a/b.png", "./x.png", ".../x.png", "..a/x.png",
            "a../x.png", "a/.../x.png", "a//b.png", "a/b/", ".hidden/x.png",
            "..hidden", "a/..hidden/x.png", "....", "a/..../b.png",
            "..a/..b/..c.png", "a/./b/./c.png", ".. ..", "x/..y/z.png",
    };

    @Test
    void exactDotDotSegmentsTraverse() {
        for (String path : TRAVERSING) {
            assertTrue(TraversalSegment.hasTraversalSegment(path), path);
        }
    }

    @Test
    void nearMissSegmentsStayOrdinary() {
        for (String path : ORDINARY) {
            assertFalse(TraversalSegment.hasTraversalSegment(path), path);
        }
    }
}
