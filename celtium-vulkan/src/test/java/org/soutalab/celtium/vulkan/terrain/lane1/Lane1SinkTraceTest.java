package org.soutalab.celtium.vulkan.terrain.lane1;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Behaviour of the Lane 1 sink trace's pure half: the arming parse, the disarmed
 * no-op identity, per-layer per-frame counting with the frame-advance flush, and
 * the cumulative summary (including the record-target switch count). The device
 * seats themselves are pinned by {@link Lane1SinkTraceWiringTest}.
 */
class Lane1SinkTraceTest {

    private final List<String> lines = new ArrayList<>();

    @BeforeEach
    void setUp() {
        Lane1SinkTrace.resetForTest();
        lines.clear();
    }

    @AfterEach
    void tearDown() {
        Lane1SinkTrace.resetForTest();
    }

    private void arm() {
        Lane1SinkTrace.setArmedForTest(true);
        Lane1SinkTrace.setLineSinkForTest(lines::add);
    }

    @Test
    void armingParseAcceptsOnlyOneAndTrue() {
        assertTrue(Lane1SinkTrace.parseArmed("1"));
        assertTrue(Lane1SinkTrace.parseArmed("true"));
        assertTrue(Lane1SinkTrace.parseArmed("TRUE"));
        assertFalse(Lane1SinkTrace.parseArmed("0"));
        assertFalse(Lane1SinkTrace.parseArmed("false"));
        assertFalse(Lane1SinkTrace.parseArmed("yes"));
        assertFalse(Lane1SinkTrace.parseArmed(""));
        assertFalse(Lane1SinkTrace.parseArmed(null));
    }

    @Test
    void disarmedNotesAreNoOpsAndSummaryIsEmpty() {
        assertFalse(Lane1SinkTrace.armed());
        Lane1SinkTrace.noteEntry(10L, 0);
        Lane1SinkTrace.noteGuard(0, Lane1SinkTrace.GUARD_CMD);
        Lane1SinkTrace.noteRecord(0, 0x11L, 0x22L);
        Lane1SinkTrace.noteCpuPass(10L, 0, 100, 600L);
        Lane1SinkTrace.noteSink(10L, 0, 4, 100, 4, 0, 0, 0);
        Lane1SinkTrace.noteCountDraw(10L, 0);
        Lane1SinkTrace.noteEntry(11L, 0);
        assertEquals("", Lane1SinkTrace.summary());
        assertTrue(lines.isEmpty());
    }

    @Test
    void frameFlushPrintsPerLayerLinesWithTheSeatsCounts() {
        arm();
        // Frame 10: SOLID reaches the sink, TRANSLUCENT is guard-refused, CUTOUT absent.
        Lane1SinkTrace.noteEntry(10L, 0);
        Lane1SinkTrace.noteRecord(0, 0x1000L, 0x2000L);
        Lane1SinkTrace.noteCpuPass(10L, 0, 1254, 11282L);
        Lane1SinkTrace.noteSink(10L, 0, 38, 1254, 38, 0, 0, 0);
        Lane1SinkTrace.noteEntry(10L, 2);
        Lane1SinkTrace.noteGuard(2, Lane1SinkTrace.GUARD_NOT_RECORDING);
        // The first note of frame 11 flushes frame 10.
        Lane1SinkTrace.noteEntry(11L, 0);

        assertEquals(2, lines.size());
        String solid = lines.get(0);
        assertTrue(solid.contains("CELTIUM_LANE1_SINK frame=10 layer=SOLID"), solid);
        assertTrue(solid.contains("entry=1"), solid);
        assertTrue(solid.contains("record=1"), solid);
        assertTrue(solid.contains("cpuCmd=1254"), solid);
        assertTrue(solid.contains("cpuQuad=11282"), solid);
        assertTrue(solid.contains("stagedCmd=1254"), solid);
        assertTrue(solid.contains("drawIndirect=38"), solid);
        assertTrue(solid.contains("target=0x1000"), solid);
        assertTrue(solid.contains("fb=0x2000"), solid);
        String translucent = lines.get(1);
        assertTrue(translucent.contains("layer=TRANSLUCENT"), translucent);
        assertTrue(translucent.contains("guardNotRecording=1"), translucent);
        assertTrue(translucent.contains("record=0"), translucent);
        assertTrue(translucent.contains("cpuCmd=0"), translucent);
    }

    @Test
    void indirectSeatsAreCountedSeparatelyFromTheCpuOnes() {
        arm();
        Lane1SinkTrace.noteEntry(20L, 1);
        Lane1SinkTrace.noteRecord(1, 0x30L, 0x40L);
        Lane1SinkTrace.noteIndirectPass(20L, 1);
        Lane1SinkTrace.noteCountDraw(20L, 1);
        Lane1SinkTrace.noteCountDraw(20L, 1);
        Lane1SinkTrace.noteEntry(21L, 1);

        assertEquals(1, lines.size());
        String cutout = lines.get(0);
        assertTrue(cutout.contains("layer=CUTOUT"), cutout);
        assertTrue(cutout.contains("indPass=1"), cutout);
        assertTrue(cutout.contains("countDraw=2"), cutout);
        assertTrue(cutout.contains("cpuPass=0"), cutout);
    }

    @Test
    void suppressionAndHoldAreCountedAheadOfTheGuards() {
        arm();
        Lane1SinkTrace.noteEntry(30L, 0);
        Lane1SinkTrace.notePackSuppressed(0);
        Lane1SinkTrace.noteEntry(30L, 2);
        Lane1SinkTrace.noteCaptureHeld(2);
        Lane1SinkTrace.noteEntry(31L, 0);

        assertEquals(2, lines.size());
        assertTrue(lines.get(0).contains("pack=1"), lines.get(0));
        assertTrue(lines.get(0).contains("record=0"), lines.get(0));
        assertTrue(lines.get(1).contains("hold=1"), lines.get(1));
    }

    @Test
    void summaryAccumulatesAcrossFramesAndCountsTargetSwitches() {
        arm();
        Lane1SinkTrace.noteEntry(40L, 0);
        Lane1SinkTrace.noteRecord(0, 0xAAL, 0x1L);
        Lane1SinkTrace.noteCpuPass(40L, 0, 10, 60L);
        Lane1SinkTrace.noteEntry(41L, 0);
        Lane1SinkTrace.noteRecord(0, 0xBBL, 0x2L);
        Lane1SinkTrace.noteCpuPass(41L, 0, 5, 30L);
        Lane1SinkTrace.noteSink(41L, 0, 1, 5, 1, 0, 0, 0);

        String summary = Lane1SinkTrace.summary();
        assertTrue(summary.contains("sinkTraceFrames=1"), summary);
        assertTrue(summary.contains("sinkTargetSwitches=1"), summary);
        assertTrue(summary.contains("sinkSOLIDEntry=2"), summary);
        assertTrue(summary.contains("sinkSOLIDRecord=2"), summary);
        assertTrue(summary.contains("sinkSOLIDCpuCmd=15"), summary);
        assertTrue(summary.contains("sinkSOLIDStagedCmd=5"), summary);
    }

    @Test
    void outOfRangeLayersAndGuardsAreIgnored() {
        arm();
        Lane1SinkTrace.noteEntry(50L, -1);
        Lane1SinkTrace.noteEntry(50L, 3);
        Lane1SinkTrace.noteGuard(0, -1);
        Lane1SinkTrace.noteGuard(0, 6);
        Lane1SinkTrace.noteCpuPass(50L, 7, 10, 10L);
        Lane1SinkTrace.noteEntry(51L, 0);
        assertTrue(lines.isEmpty());
        assertTrue(Lane1SinkTrace.summary().contains("sinkSOLIDEntry=1"),
                Lane1SinkTrace.summary());
    }

    @Test
    void negativeFrameIdsDoNotAdvanceTheFrame() {
        arm();
        Lane1SinkTrace.noteEntry(60L, 0);
        Lane1SinkTrace.noteCpuPass(-1L, 0, 3, 18L);
        assertTrue(lines.isEmpty());
        Lane1SinkTrace.noteEntry(61L, 0);
        assertEquals(1, lines.size());
        assertTrue(lines.get(0).contains("frame=60"), lines.get(0));
        assertTrue(lines.get(0).contains("cpuCmd=3"), lines.get(0));
    }
}
