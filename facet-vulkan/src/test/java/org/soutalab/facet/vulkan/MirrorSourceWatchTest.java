package org.soutalab.facet.vulkan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * The signature watch that aims the {@code FACET_MIRROR_SOURCE} readout (glprobe
 * evolution stage 1, design section 4.1): GL names are assigned per run and cannot
 * be aimed at staging time, so the watch names fills by the attributes that are
 * deterministic then - size and source kind. These tests pin the grammar
 * ({@code <width>x<height>:<source>}, {@code *} for any source), the exact-size
 * matching, and the lenient parse: a malformed entry is skipped, never fatal,
 * because the property is a diagnostic read once at class load and a typo must
 * not cost the run.
 */
final class MirrorSourceWatchTest {

    @Test
    void absentAndEmptySpecsMatchNothing() {
        assertTrue(MirrorSourceWatch.parse(null).isEmpty(), "an absent property is the empty watch");
        assertTrue(MirrorSourceWatch.parse("").isEmpty(), "an empty property is the empty watch");
        assertTrue(MirrorSourceWatch.parse("   ").isEmpty(), "a blank property is the empty watch");
        assertNull(MirrorSourceWatch.parse("").match(2, 2, "capture"),
                "the empty watch aims at nothing - the pre-stage-1 behaviour");
    }

    @Test
    void anEntryMatchesItsExactSizeAndSource() {
        MirrorSourceWatch watch = MirrorSourceWatch.parse("2x2:capture");

        assertEquals(1, watch.size());
        MirrorSourceWatch.Entry hit = watch.match(2, 2, "capture");
        assertNotNull(hit, "the fill with the watched size and source matches");
        assertEquals("2x2:capture", hit.spec(), "the entry keeps its written form for the printed line");
        assertNull(watch.match(2, 2, "announcement"), "a different source kind at the same size misses");
        assertNull(watch.match(4, 4, "capture"), "the same source at a different size misses");
        assertNull(watch.match(2, 3, "capture"), "height is part of the signature");
    }

    @Test
    void aWildcardEntryMatchesAnySourceAtItsSize() {
        MirrorSourceWatch watch = MirrorSourceWatch.parse("2x2:*");

        assertNotNull(watch.match(2, 2, "capture"), "the wildcard covers the capture kind");
        assertNotNull(watch.match(2, 2, "announcement"), "the wildcard covers the announcement kind");
        assertNotNull(watch.match(2, 2, "announced-int[]"), "the wildcard covers the int[] kind");
        assertNull(watch.match(16, 16, "capture"), "the wildcard does not widen the size");
    }

    @Test
    void severalEntriesAimIndependently() {
        MirrorSourceWatch watch = MirrorSourceWatch.parse("2x2:capture, 256x256:announcement");

        assertEquals(2, watch.size());
        assertNotNull(watch.match(2, 2, "capture"));
        assertNotNull(watch.match(256, 256, "announcement"));
        assertNull(watch.match(256, 256, "capture"), "entries do not cross-match");
        assertEquals("256x256:announcement", watch.match(256, 256, "announcement").spec(),
                "the matching entry is the one reported, not the first");
    }

    @Test
    void malformedEntriesAreSkippedAndTheRestStillAim() {
        MirrorSourceWatch watch = MirrorSourceWatch.parse(
                "garbage, 2x:capture, 2x2:, :capture, 0x0:capture, -2x2:capture, 2x2:capture, junk");

        assertEquals(1, watch.size(), "only the well-formed entry survives: " + watch.size());
        assertNotNull(watch.match(2, 2, "capture"), "the surviving entry still aims");
    }

    @Test
    void anAllMalformedSpecIsTheEmptyWatch() {
        MirrorSourceWatch watch = MirrorSourceWatch.parse("nonsense, also-nonsense");

        assertTrue(watch.isEmpty(), "nothing parseable means nothing aimed");
        assertNull(watch.match(2, 2, "capture"));
    }
}
