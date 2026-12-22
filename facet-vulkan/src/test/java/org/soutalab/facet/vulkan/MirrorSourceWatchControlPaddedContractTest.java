package org.soutalab.facet.vulkan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * Property whitespace is ASCII: a control pad (at or below space, which
 * {@code String.trim} removes) must not aim the mirror-source watch as
 * canonical, exactly as an em-space pad already drops as malformed.
 */
final class MirrorSourceWatchControlPaddedContractTest {

    @Test
    void controlPaddedEntriesDoNotAimTheWatch() {
        assertTrue(MirrorSourceWatch.parse("\u001c64x64:capture").isEmpty(),
                "a control-padded entry drops like an em-space-padded one");
        assertTrue(MirrorSourceWatch.parse("\u200364x64:capture").isEmpty(),
                "an em-space-padded entry drops (unchanged)");
        assertTrue(MirrorSourceWatch.parse("64x\u000164:capture").isEmpty(),
                "a control-padded height drops");
        assertNull(MirrorSourceWatch.parse("64x64:\u001dcapture").match(64, 64, "capture"),
                "a control-padded source keeps its pad and misses");
        assertTrue(MirrorSourceWatch.parse("\u001c").isEmpty(),
                "a control-only spec is not blank-canonical; it parses to the empty watch");
    }

    @Test
    void canonicalAndAsciiPaddedEntriesStillAim() {
        MirrorSourceWatch watch = MirrorSourceWatch.parse("64x64:capture");
        assertEquals(1, watch.size());
        assertNotNull(watch.match(64, 64, "capture"));

        MirrorSourceWatch padded = MirrorSourceWatch.parse(" 64x64 : capture , 32x32:* ");
        assertEquals(2, padded.size(), "ASCII-padded entries still parse");
        assertNotNull(padded.match(64, 64, "capture"));
        assertNotNull(padded.match(32, 32, "announcement"), "the wildcard still aims at any source");

        assertTrue(MirrorSourceWatch.parse(null).isEmpty());
        assertTrue(MirrorSourceWatch.parse("").isEmpty());
        assertTrue(MirrorSourceWatch.parse("   ").isEmpty());
        assertTrue(MirrorSourceWatch.parse("garbage").isEmpty(), "malformed entries still drop");
    }
}
