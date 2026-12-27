package org.soutalab.facet.vulkan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * The mirror-source watch entries are read from bounds in the raw property
 * instead of a regex split plus trimmed/substring copies per entry, size and
 * source; the grammar is unchanged, including malformed entries dropping,
 * ASCII-only token whitespace, and plain-ASCII-digit sizes.
 */
final class MirrorSourceWatchBoundsContractTest {

    @Test
    void canonicalAndMultipleEntriesAreUnchanged() {
        MirrorSourceWatch watch = MirrorSourceWatch.parse("2x2:capture, 256x256:announcement");
        assertEquals(2, watch.size());
        assertEquals("2x2:capture", watch.match(2, 2, "capture").spec());
        assertEquals("256x256:announcement", watch.match(256, 256, "announcement").spec());
        assertNull(watch.match(256, 256, "capture"));

        MirrorSourceWatch padded = MirrorSourceWatch.parse(" 064x64 : capture , 32x32:* ");
        assertEquals(2, padded.size(), "ASCII pads and leading zeros still parse");
        assertEquals("064x64 : capture", padded.match(64, 64, "capture").spec(),
                "the stored spec is the ASCII-trimmed entry as written");
        assertNotNull(padded.match(32, 32, "announced-int[]"), "the wildcard still aims");
    }

    @Test
    void emptyAndMalformedEntriesStillDrop() {
        assertTrue(MirrorSourceWatch.parse(null).isEmpty());
        assertTrue(MirrorSourceWatch.parse("").isEmpty());
        assertTrue(MirrorSourceWatch.parse("   ").isEmpty());
        assertTrue(MirrorSourceWatch.parse(",,,").isEmpty());
        MirrorSourceWatch watch = MirrorSourceWatch.parse(
                ",garbage, 2x:capture, 2x2:, :capture, 0x0:capture, -2x2:capture,, 2x2:capture,");
        assertEquals(1, watch.size(), "only the well-formed entry survives");
        assertNotNull(watch.match(2, 2, "capture"));
    }

    @Test
    void controlAndUnicodePadsStillKeepTheirPad() {
        assertTrue(MirrorSourceWatch.parse("\u001c64x64:capture").isEmpty());
        assertTrue(MirrorSourceWatch.parse("\u200364x64:capture").isEmpty());
        assertTrue(MirrorSourceWatch.parse("64x\u000164:capture").isEmpty());
        assertNull(MirrorSourceWatch.parse("64x64:\u001dcapture").match(64, 64, "capture"),
                "a control-padded source keeps its pad and misses");
        assertTrue(MirrorSourceWatch.parse("\u001c").isEmpty());
    }

    @Test
    void sizeSpellingEdgesAreUnchanged() {
        assertEquals(1, MirrorSourceWatch.parse("2147483647x1:capture").size(),
                "Integer.MAX_VALUE still parses");
        assertEquals(1, MirrorSourceWatch.parse("00000000000000000064x64:capture").size(),
                "long leading zeros still parse to their value");
        assertTrue(MirrorSourceWatch.parse("2147483648x1:capture").isEmpty(),
                "overflow still drops the entry");
        assertTrue(MirrorSourceWatch.parse("0002147483648x1:capture").isEmpty(),
                "overflow behind leading zeros still drops the entry");
        assertTrue(MirrorSourceWatch.parse("+64x64:capture").isEmpty());
        assertTrue(MirrorSourceWatch.parse("\u0666\u0664x64:capture").isEmpty());
        assertTrue(MirrorSourceWatch.parse("64x64:a:b").isEmpty(),
                "a second colon still lands in the size and drops the entry");
        assertTrue(MirrorSourceWatch.parse("64x:capture").isEmpty());
        assertTrue(MirrorSourceWatch.parse("x64:capture").isEmpty());
    }
}
