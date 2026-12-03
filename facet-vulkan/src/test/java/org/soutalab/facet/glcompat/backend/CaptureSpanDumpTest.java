package org.soutalab.facet.glcompat.backend;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.ByteBuffer;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryUtil;

/**
 * The capture-span census's contract (DIAG-R287-B-LEG section 6): the
 * payload is copied at the guest's call, so a later refill of the guest's
 * staging buffer cannot rewrite what the census holds; the span comparison
 * classifies lit-at-hand-over-but-dark-in-the-shadow vertices as lateDark
 * (the H-D1 signature) and already-dark hand-overs as snapDark tracking
 * shadDark (the H-D2 signature); uncovered spans count as noSnap rather
 * than as agreement; and the aggregation splits by (program, pass) with
 * the unreadable form counted.
 */
class CaptureSpanDumpTest {

    private static final int NAME = 7;
    private ByteBuffer guest;

    @BeforeEach
    void setUp() {
        CaptureSpanDump.resetForTest();
        CaptureSpanDump.setEnabledForTest(true);
    }

    @AfterEach
    void tearDown() {
        if (guest != null) {
            MemoryUtil.memFree(guest);
            guest = null;
        }
        CaptureSpanDump.setEnabledForTest(false);
        CaptureSpanDump.resetForTest();
    }

    /** Guest memory holding one 12-byte vertex per light pair, the pair at offset 4. */
    private long guestWith(int[][] lightPairs) {
        guest = MemoryUtil.memAlloc(lightPairs.length * 12);
        for (int v = 0; v < lightPairs.length; v++) {
            guest.put(v * 12 + 4, (byte) lightPairs[v][0]);
            guest.put(v * 12 + 5, (byte) lightPairs[v][1]);
        }
        return MemoryUtil.memAddress(guest);
    }

    /** A shadow in the family's form: 12-byte vertices, the light pair at offset 4. */
    private static ByteBuffer shadowWith(int[][] lightPairs) {
        ByteBuffer shadow = ByteBuffer.allocate(lightPairs.length * 12);
        for (int v = 0; v < lightPairs.length; v++) {
            shadow.put(v * 12 + 4, (byte) lightPairs[v][0]);
            shadow.put(v * 12 + 5, (byte) lightPairs[v][1]);
        }
        return shadow;
    }

    @Test
    void callTimeCopySurvivesTheGuestsStagingRefill() {
        int[][] lit = {{3, 200}, {14, 255}, {1, 90}};
        long address = guestWith(lit);
        CaptureSpanDump.noteBufferData(NAME, lit.length * 12L, address);
        // The guest refills its staging buffer with dark bytes (H-D1's race).
        for (int v = 0; v < lit.length; v++) {
            guest.put(v * 12 + 4, (byte) 0);
            guest.put(v * 12 + 5, (byte) 0);
        }
        // A shadow holding the handed-over bytes agrees with the image.
        long[] faithful = CaptureSpanDump.scanCompare(NAME, shadowWith(lit), 4, 12, 3);
        assertArrayEquals(new long[]{3, 0, 0, 0, 0, 0, 0, 0, 0}, faithful);
        // A shadow holding the refilled bytes is lateDark on every vertex.
        long[] raced = CaptureSpanDump.scanCompare(NAME,
                shadowWith(new int[][]{{0, 0}, {0, 0}, {0, 0}}), 4, 12, 3);
        assertArrayEquals(new long[]{3, 0, 3, 0, 3, 3, 0, 3, 0}, raced);
    }

    @Test
    void darkAtHandOverReadsAsSnapDarkNotLateDark() {
        int[][] dark = {{0, 0}, {0, 0}};
        long address = guestWith(dark);
        CaptureSpanDump.noteBufferData(NAME, dark.length * 12L, address);
        long[] cmp = CaptureSpanDump.scanCompare(NAME, shadowWith(dark), 4, 12, 2);
        assertArrayEquals(new long[]{2, 2, 2, 2, 2, 0, 0, 0, 0}, cmp);
    }

    @Test
    void subDataMergesOverTheRespecImage() {
        int[][] lit = {{9, 200}, {9, 200}, {9, 200}, {9, 200}};
        long address = guestWith(lit);
        CaptureSpanDump.noteBufferData(NAME, lit.length * 12L, address);
        // A zeroed sub-write over vertices 1..2 darkens their pairs (image 16..17, 28..29).
        ByteBuffer patch = MemoryUtil.memCalloc(24);
        try {
            CaptureSpanDump.noteBufferSubData(NAME, 12, 24, MemoryUtil.memAddress(patch));
        } finally {
            MemoryUtil.memFree(patch);
        }
        int[][] merged = {{9, 200}, {0, 0}, {0, 0}, {9, 200}};
        long[] cmp = CaptureSpanDump.scanCompare(NAME, shadowWith(merged), 4, 12, 4);
        assertEquals(2, cmp[CaptureSpanDump.S_SNAPDARK]);
        assertEquals(2, cmp[CaptureSpanDump.S_SHADDARK]);
        assertEquals(0, cmp[CaptureSpanDump.S_DIFF]);
        assertEquals(0, cmp[CaptureSpanDump.S_NOSNAP]);
    }

    @Test
    void respecWithoutDataLeavesTheSpanUncovered() {
        CaptureSpanDump.noteBufferData(NAME, 24, 0L);
        long[] cmp = CaptureSpanDump.scanCompare(NAME,
                shadowWith(new int[][]{{0, 0}, {5, 5}}), 4, 12, 2);
        assertEquals(2, cmp[CaptureSpanDump.S_NOSNAP]);
        assertEquals(0, cmp[CaptureSpanDump.S_SNAPDARK]);
        assertEquals(1, cmp[CaptureSpanDump.S_SHADDARK]);
    }

    @Test
    void oversizeSubDataWriteIsSkippedAndCounted() {
        long address = guestWith(new int[][]{{1, 1}});
        CaptureSpanDump.noteBufferSubData(NAME, CaptureSpanDump.MAX_BUFFER_BYTES, 16, address);
        assertEquals(1, CaptureSpanDump.skippedWritesForTest());
        assertEquals(0, CaptureSpanDump.snapImageForTest(NAME).length);
        assertEquals(0, CaptureSpanDump.lastSeqForTest(NAME));
    }

    @Test
    void scanCompareRefusesSpansOutsideTheShadow() {
        long address = guestWith(new int[][]{{0, 0}, {1, 1}});
        CaptureSpanDump.noteBufferData(NAME, 24, address);
        ByteBuffer shadow = shadowWith(new int[][]{{0, 0}, {1, 1}});
        assertNull(CaptureSpanDump.scanCompare(NAME, shadow, 4, 12, 3));
        assertNull(CaptureSpanDump.scanCompare(NAME, shadow, 4, 12, 0));
        assertNull(CaptureSpanDump.scanCompare(NAME, shadow, -1, 12, 2));
    }

    @Test
    void aggregationSplitsByPassAndCountsUnreadable() {
        // S slots: scanned, snapDark, shadDark, snapC1z, shadC1z, lateDark, lateLit, diff, noSnap.
        CaptureSpanDump.noteDraw(41, 0, NAME, 4, new long[]{100, 10, 40, 12, 40, 25, 0, 30, 5});
        CaptureSpanDump.noteDraw(41, 0, NAME, 4, new long[]{50, 0, 0, 0, 0, 0, 0, 0, 50});
        CaptureSpanDump.noteDraw(41, 2, NAME, 4, new long[]{10, 10, 10, 10, 10, 0, 0, 0, 0});
        CaptureSpanDump.noteUnreadable(41, 0);
        Map<Long, long[]> table = CaptureSpanDump.tableForTest();
        assertEquals(4, CaptureSpanDump.familyDrawsForTest());
        // A slots: draws, verts, snapDark, shadDark, snapC1z, shadC1z, lateDark, lateLit, diff, noSnap, unreadable.
        assertArrayEquals(new long[]{3, 150, 10, 40, 12, 40, 25, 0, 30, 55, 1},
                table.get(CaptureSpanDump.key(41, 0)));
        assertArrayEquals(new long[]{1, 10, 10, 10, 10, 10, 0, 0, 0, 0, 0},
                table.get(CaptureSpanDump.key(41, 2)));
    }

    @Test
    void tableLinesCarryTheStoreStateInTheHeader() {
        Map<Long, long[]> table = Map.of(CaptureSpanDump.key(41, 0),
                new long[]{2, 150, 10, 40, 12, 40, 25, 0, 30, 55, 1});
        List<String> lines = CaptureSpanDump.tableLines(65536, table, 3, 123456, 2);
        assertEquals("CSNAPSHOT draws=65536 buckets=1 snapBuffers=3 snapBytes=123456 snapSkipped=2",
                lines.get(0));
        assertTrue(lines.get(1).contains("prog=41 pass=0"));
        assertTrue(lines.get(1).contains("lateDark=25"));
        assertTrue(lines.get(1).contains("noSnap=55"));
        assertTrue(lines.get(1).contains("unreadable=1"));
    }

    @Test
    void detailLineNamesTheBufferSpanAndLastWrite() {
        long[] cmp = new long[]{32, 0, 30, 0, 30, 28, 0, 30, 2};
        assertEquals("prog=41 pass=2 buffer=7 spanOff=4 lastSeq=99 verts=32"
                        + " lateDark=28 diffVerts=30 noSnap=2",
                CaptureSpanDump.detailLine(41, 2, NAME, 4, 99, cmp));
    }

    @Test
    void disabledHooksRecordNothing() {
        CaptureSpanDump.setEnabledForTest(false);
        long address = guestWith(new int[][]{{0, 0}});
        CaptureSpanDump.noteBufferData(NAME, 12, address);
        CaptureSpanDump.noteDraw(41, 0, NAME, 4, new long[]{1, 1, 1, 1, 1, 0, 0, 0, 0});
        assertNull(CaptureSpanDump.snapImageForTest(NAME));
        assertEquals(0, CaptureSpanDump.familyDrawsForTest());
        CaptureSpanDump.setEnabledForTest(true);
        long[] cmp = CaptureSpanDump.scanCompare(NAME,
                shadowWith(new int[][]{{0, 0}}), 4, 12, 1);
        assertEquals(1, cmp[CaptureSpanDump.S_NOSNAP]);
    }
}
