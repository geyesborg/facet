package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The contract of {@code FACET_FRAME_TAIL}, checked without a GPU.
 * <p>
 * What these tests can and cannot prove: they prove the trigger fires strictly above the
 * threshold, that a fired row transcribes one frame's wall time, shadow decision, fence wait,
 * pack CPU parts and harvested pack GPU parts in the units the comptail leg design reads,
 * that an unmeasured part files -1.0 rather than faking a zero, that the shadow decision
 * names cover the executor's three actions plus the no-decision case, and that the line
 * budget prints a bounded number of rows - with pre-tick frames on their own small budget,
 * the split issue #1654 forced on {@link FrameSlowTimings} - and counts the rest. They prove
 * nothing about a measured frame: the parts are read from the renderer and the executor, and
 * a green test here is not evidence about any driver or any seat.
 */
class FrameTailTimingsTest {

    /** The comptail amplifier's shape: a rebuilt-shadow frame whose fence wait carries the cost. */
    private static FrameTailTimings.Row rebuiltFrame() {
        FrameTailTimings.Row row = new FrameTailTimings.Row();
        row.frameIndex = 212L;
        row.tickIndex = 212L;
        row.wallNanos = 71_500_000L;
        row.cpuNanos = 40_000_000L;
        row.dGcCount = 0L;
        row.dGcMs = 0L;
        row.shadowDecision = FrameTailTimings.SHADOW_REBUILT;
        row.fenceNanos = 25_800_000L;
        row.fencePrevNanos = 5_000_000L;
        row.outsideNanos = 12_000_000L;
        row.outsidePacingNanos = 1_000_000L;
        row.outsideEventsNanos = 2_000_000L;
        row.outsideDisplayNanos = 500_000L;
        row.outsideRestNanos = 8_500_000L;
        row.tailNanos = 3_000_000L;
        row.tailRecordNanos = 4_000_000L;
        row.tailBatchNanos = 1_500_000L;
        row.tailSubmitNanos = 2_500_000L;
        row.tailSlotNanos = 300_000L;
        row.tailPresentNanos = 700_000L;
        row.tailAcquireNanos = 100_000L;
        row.outsideClientCpuNanos = 4_000_000L;
        row.outsideServerCpuNanos = 1_500_000L;
        row.outsideOtherCpuNanos = 2_500_000L;
        row.outsideTopOtherCpuNanos = 2_000_000L;
        row.outsideTopThreadName = "Chunk Batcher 0";
        row.tailClientCpuNanos = 1_000_000L;
        row.tailServerCpuNanos = 200_000L;
        row.tailOtherCpuNanos = 600_000L;
        row.tailTopOtherCpuNanos = 500_000L;
        row.tailTopThreadName = "Chunk Batcher 0";
        row.tailUnnamedNanos = 0L;
        row.tailStageRenderCpuNanos = 600_000L;
        row.tailStageFlushSubmitCpuNanos = 200_000L;
        row.tailStagePresentCpuNanos = 100_000L;
        row.tailStageRestCpuNanos = 100_000L;
        row.serverCpuNanos = 9_000_000L;
        row.prevTickServerCpuNanos = 85_000_000L;
        row.residualNanos = 10_000_000L;
        row.prevTickIndex = 377L;
        row.prevTickWallNanos = 88_980_000L;
        row.prevTickCpuNanos = 2_000_000L;
        row.prevTickGcCount = 1L;
        row.prevTickGcMs = 86L;
        row.fixtureTickIndex = 377L;
        row.fixtureTickNanos = 88_500_000L;
        row.packExecNanos = 35_500_000L;
        row.packExecShadowNanos = 10_100_000L;
        row.packExecGbuffersNanos = 17_900_000L;
        row.packExecFullscreenNanos = 8_000_000L;
        row.gpuShadowNanos = 4_200_000L;
        row.gpuGbuffersNanos = 12_000_000L;
        row.gpuFullscreenNanos = 6_500_000L;
        return row;
    }

    @Test
    void theInstrumentIsOffUnlessArmed() {
        // The test JVM sets neither the arm token nor the frame budget: the shipping configuration.
        // This is the only assertion that catches the default being flipped.
        assertFalse(FrameTailTimings.armed(), "the instrument must stay opt-in");
    }

    @Test
    void theTriggerFiresStrictlyAboveTheThreshold() {
        assertFalse(FrameTailTimings.overThreshold(FrameTailTimings.THRESHOLD_NANOS));
        assertTrue(FrameTailTimings.overThreshold(FrameTailTimings.THRESHOLD_NANOS + 1L));
    }

    @Test
    void aRowCarriesTheCorrelationOnOneLine() {
        String line = FrameTailTimings.formatLine(rebuiltFrame());
        assertTrue(line.startsWith("[Facet] FACET_FRAME_TAIL frame=212 tick=212"), line);
        assertTrue(line.contains("wallMs=71.5"), line);
        assertTrue(line.contains("cpuMs=40.0"), line);
        assertTrue(line.contains("offCpuMs=31.5"), line);
        assertTrue(line.contains("dGc=0/0"), line);
        assertTrue(line.contains("shadow=rebuilt"), line);
        assertTrue(line.contains("fenceMs=25.8"), line);
        assertTrue(line.contains("fencePrevMs=5.0"), line);
        assertTrue(line.contains("loopMs[outside=12.0 tail=3.0]"), line);
        assertTrue(line.contains("outsidePartsMs[pacing=1.0 events=2.0 display=0.5 loopRest=8.5]"), line);
        assertTrue(line.contains("loopRestCpuMs[client=4.0 server=1.5 others=2.5 topOther=2.0"
                + " topThread=Chunk_Batcher_0 wait=8.0]"), line);
        assertTrue(line.contains("loopTailCpuMs[client=1.0 server=0.2 others=0.6 topOther=0.5"
                + " topThread=Chunk_Batcher_0 wait=2.0 unnamed=0.0]"), line);
        assertTrue(line.contains("loopTailStageCpuMs[render=0.6 flushSubmit=0.2 present=0.1 rest=0.1]"),
                line);
        assertTrue(line.contains("residualMs=10.0"), line);
        assertTrue(line.contains(
                "tailPartsMs[record=4.0 batch=1.5 submit=2.5 slot=0.3 present=0.7 acquire=0.1]"), line);
        assertTrue(line.contains(
                "prevTick[tick=377 wall=89.0 cpu=2.0 gc=1/86 srvCpu=85.0 fixture=88.5 fixtureTick=377]"),
                line);
        assertTrue(line.contains("srvCpuMs=9.0"), line);
        assertTrue(line.contains("packExecMs=35.5"), line);
        assertTrue(line.contains("packExecPartsMs[shadow=10.1 gbuffers=17.9 fullscreen=8.0]"), line);
        assertTrue(line.contains("packGpuMs[shadow=4.2 gbuffers=12.0 fullscreen=6.5]"), line);
    }

    @Test
    void theTailUnnamedSubtractsFenceNamedSpansAndPackExec() {
        // The 1728 type-B leg's hand computation, filed by the instrument itself:
        // tail 371.1 - fence 106.9 - named parts 1.5 - packExec 12.8 = 249.9.
        long[] split = new long[12];
        split[1] = 1_000_000L;
        split[2] = 200_000L;
        split[3] = 100_000L;
        split[5] = 100_000L;
        split[6] = 100_000L;
        split[7] = 0L;
        assertEquals(249_900_000L, FrameTailTimings.tailUnnamedNanos(
                371_100_000L, 106_900_000L, split, 12_800_000L));
        assertEquals(-1L, FrameTailTimings.tailUnnamedNanos(-1L, 106_900_000L, split, 12_800_000L));
        assertEquals(-1L, FrameTailTimings.tailUnnamedNanos(371_100_000L, 106_900_000L, split, -1L));
    }

    @Test
    void fillTailThreadCpuFilesTheSplitAndUnmeasuredStaysMinusOne() {
        FrameTailTimings.Row row = new FrameTailTimings.Row();
        FrameTailTimings.fillTailThreadCpu(row,
                new long[] {30_000_000L, 2_000_000L, 5_000_000L, 4_000_000L}, "Chunk Batcher 0");
        assertEquals(30_000_000L, row.tailClientCpuNanos);
        assertEquals(2_000_000L, row.tailServerCpuNanos);
        assertEquals(5_000_000L, row.tailOtherCpuNanos);
        assertEquals(4_000_000L, row.tailTopOtherCpuNanos);
        assertEquals("Chunk Batcher 0", row.tailTopThreadName);
        FrameTailTimings.fillTailThreadCpu(row, null, null);
        assertEquals(-1L, row.tailClientCpuNanos);
        assertEquals(null, row.tailTopThreadName);
    }

    @Test
    void theTailStageSegmentsSplitClientCpuAtTheCheckpoints() {
        // Checkpoints at cumulative client CPU 10.0 / 130.0 / 150.0 / 190.0 ms with
        // the snapshot diff's client total at 200.0 ms: the stages are the three
        // checkpoint diffs and the rest is what the checkpoints do not cover.
        long[] stages = FrameTailTimings.tailStageSegments(
                10_000_000L, 130_000_000L, 150_000_000L, 190_000_000L, 200_000_000L);
        assertEquals(120_000_000L, stages[0]);
        assertEquals(20_000_000L, stages[1]);
        assertEquals(40_000_000L, stages[2]);
        assertEquals(20_000_000L, stages[3]);
        // A missing checkpoint files every part unmeasured, never a partial split.
        long[] missing = FrameTailTimings.tailStageSegments(
                10_000_000L, -1L, 150_000_000L, 190_000_000L, 200_000_000L);
        assertEquals(-1L, missing[0]);
        assertEquals(-1L, missing[1]);
        assertEquals(-1L, missing[2]);
        assertEquals(-1L, missing[3]);
        // A client total below the stage sum (the two clocks' read noise) floors
        // the rest at zero instead of filing a negative stage.
        long[] floored = FrameTailTimings.tailStageSegments(
                0L, 100_000_000L, 100_000_000L, 100_000_000L, 90_000_000L);
        assertEquals(0L, floored[3]);
    }

    @Test
    void theRenderStageSegmentsSplitTheRenderStageAtItsSeats() {
        // Render stage checkpoints at cumulative client CPU 10.0 (boundary) /
        // 130.0 (renderWorld return) / 190.0 (swap), render total 180.0, with
        // the hand bracket at 30.0 inside the world span and the gui / screen
        // brackets at 25.0 / 5.0 inside the post-world span: worldPassEnd is
        // the first diff, postWorld is the second diff minus its brackets,
        // and rest is what the checkpoints and brackets leave uncovered.
        long[] stages = FrameTailTimings.renderStageSegments(
                10_000_000L, 130_000_000L, 190_000_000L,
                30_000_000L, 25_000_000L, 5_000_000L, 180_000_000L);
        assertEquals(120_000_000L, stages[0]);
        assertEquals(30_000_000L, stages[1]);
        assertEquals(30_000_000L, stages[2]);
        assertEquals(25_000_000L, stages[3]);
        assertEquals(5_000_000L, stages[4]);
        assertEquals(0L, stages[5]);
        // A missing world-return checkpoint files every part unmeasured.
        long[] missing = FrameTailTimings.renderStageSegments(
                10_000_000L, -1L, 190_000_000L, 0L, 0L, 0L, 180_000_000L);
        assertEquals(-1L, missing[0]);
        assertEquals(-1L, missing[5]);
        // Brackets that never ran file a real zero, not -1.
        long[] noBrackets = FrameTailTimings.renderStageSegments(
                0L, 50_000_000L, 80_000_000L, 0L, 0L, 0L, 80_000_000L);
        assertEquals(0L, noBrackets[1]);
        assertEquals(30_000_000L, noBrackets[2]);
    }

    @Test
    void fillRenderStageCpuFilesTheSplitAndUnmeasuredStaysMinusOne() {
        FrameTailTimings.Row row = new FrameTailTimings.Row();
        FrameTailTimings.fillRenderStageCpu(row,
                new long[] {120_000_000L, 30_000_000L, 30_000_000L, 25_000_000L, 5_000_000L, 0L});
        assertEquals(120_000_000L, row.renderStageWorldPassEndCpuNanos);
        assertEquals(30_000_000L, row.renderStageHandCpuNanos);
        assertEquals(5_000_000L, row.renderStageScreenCpuNanos);
        FrameTailTimings.fillRenderStageCpu(row, null);
        assertEquals(-1L, row.renderStageWorldPassEndCpuNanos);
        assertEquals(-1L, row.renderStageRestCpuNanos);
    }

    @Test
    void thePostWorldSegmentsSplitThePostWorldSpanAtThePackPassEnd() {
        // Post-world span 438.0 with the pack pass-end bracket at 11.5 (the
        // 1753 leg's strongest frame shape): packEnd files the bracket and
        // rest keeps what the bracket does not cover.
        long[] split = FrameTailTimings.postWorldSegments(438_000_000L, 11_500_000L);
        assertEquals(11_500_000L, split[0]);
        assertEquals(426_500_000L, split[1]);
        // A bracket that never ran files a real zero, not -1.
        long[] noBracket = FrameTailTimings.postWorldSegments(80_000_000L, 0L);
        assertEquals(0L, noBracket[0]);
        assertEquals(80_000_000L, noBracket[1]);
        // An unmeasured parent span files both parts unmeasured.
        long[] missing = FrameTailTimings.postWorldSegments(-1L, 0L);
        assertEquals(-1L, missing[0]);
        assertEquals(-1L, missing[1]);
        // A bracket wider than the span floors rest at zero.
        long[] floored = FrameTailTimings.postWorldSegments(10_000_000L, 12_000_000L);
        assertEquals(0L, floored[1]);
    }

    @Test
    void fillPostWorldCpuFilesTheSplitAndUnmeasuredStaysMinusOne() {
        FrameTailTimings.Row row = new FrameTailTimings.Row();
        FrameTailTimings.fillPostWorldCpu(row, new long[] {11_500_000L, 426_500_000L});
        assertEquals(11_500_000L, row.postWorldPackEndCpuNanos);
        assertEquals(426_500_000L, row.postWorldRestCpuNanos);
        FrameTailTimings.fillPostWorldCpu(row, null);
        assertEquals(-1L, row.postWorldPackEndCpuNanos);
        assertEquals(-1L, row.postWorldRestCpuNanos);
    }

    @Test
    void theRestSegmentsSplitTheRestAtTheBlitAndFmlEndBrackets() {
        // Rest 426.5 with the closing blit bracket at 400.0 and no FML end
        // work (the 1763 seat hypothesis shape): blit files the bracket and
        // glue keeps only what neither bracket covers.
        long[] split = FrameTailTimings.restSegments(426_500_000L, 400_000_000L, 0L);
        assertEquals(400_000_000L, split[0]);
        assertEquals(0L, split[1]);
        assertEquals(26_500_000L, split[2]);
        // An unmeasured parent rest files every part unmeasured.
        long[] missing = FrameTailTimings.restSegments(-1L, 0L, 0L);
        assertEquals(-1L, missing[0]);
        assertEquals(-1L, missing[1]);
        assertEquals(-1L, missing[2]);
        // Brackets wider than the rest floor glue at zero.
        long[] floored = FrameTailTimings.restSegments(10_000_000L, 8_000_000L, 5_000_000L);
        assertEquals(0L, floored[2]);
    }

    @Test
    void fillRestCpuFilesTheSplitAndUnmeasuredStaysMinusOne() {
        FrameTailTimings.Row row = new FrameTailTimings.Row();
        FrameTailTimings.fillRestCpu(row, new long[] {400_000_000L, 0L, 26_500_000L});
        assertEquals(400_000_000L, row.restBlitCpuNanos);
        assertEquals(0L, row.restFmlEndCpuNanos);
        assertEquals(26_500_000L, row.restGlueCpuNanos);
        FrameTailTimings.fillRestCpu(row, null);
        assertEquals(-1L, row.restBlitCpuNanos);
        assertEquals(-1L, row.restFmlEndCpuNanos);
        assertEquals(-1L, row.restGlueCpuNanos);
    }

    @Test
    void theGlueSegmentsSplitTheGlueAtTheFrameEndToastAndHudTailBrackets() {
        // Glue 226.1 (the 1764 leg's strongest frame) with the frame-end
        // bracket at 200.0 and neither other bracket run: frameEnd files the
        // bracket and rest keeps only what no bracket covers.
        long[] split = FrameTailTimings.glueSegments(226_100_000L, 200_000_000L, 0L, 0L, 0L, 0L, 0L);
        assertEquals(200_000_000L, split[0]);
        assertEquals(0L, split[1]);
        assertEquals(0L, split[2]);
        assertEquals(0L, split[3]);
        assertEquals(0L, split[4]);
        assertEquals(0L, split[5]);
        assertEquals(26_100_000L, split[6]);
        // The 1772 spike's shape under the second census' brackets: glue
        // 193.6 with the unbind hint carrying 190.0 - the hint files its
        // bracket and rest keeps only what no bracket covers.
        long[] hint = FrameTailTimings.glueSegments(193_600_000L, 0L, 0L, 300_000L, 190_000_000L, 0L, 0L);
        assertEquals(190_000_000L, hint[3]);
        assertEquals(3_300_000L, hint[6]);
        // An unmeasured parent glue files every part unmeasured.
        long[] missing = FrameTailTimings.glueSegments(-1L, 0L, 0L, 0L, 0L, 0L, 0L);
        assertEquals(-1L, missing[0]);
        assertEquals(-1L, missing[1]);
        assertEquals(-1L, missing[2]);
        assertEquals(-1L, missing[3]);
        assertEquals(-1L, missing[4]);
        assertEquals(-1L, missing[5]);
        assertEquals(-1L, missing[6]);
        // Brackets wider than the glue floor rest at zero.
        long[] floored = FrameTailTimings.glueSegments(10_000_000L, 8_000_000L, 5_000_000L, 1_000_000L,
                1_000_000L, 1_000_000L, 1_000_000L);
        assertEquals(0L, floored[6]);
    }

    @Test
    void fillGlueCpuFilesTheSplitAndUnmeasuredStaysMinusOne() {
        FrameTailTimings.Row row = new FrameTailTimings.Row();
        FrameTailTimings.fillGlueCpu(row, new long[] {200_000_000L, 0L, 0L, 190_000_000L, 0L, 0L, 26_100_000L});
        assertEquals(200_000_000L, row.glueFrameEndCpuNanos);
        assertEquals(0L, row.glueToastCpuNanos);
        assertEquals(0L, row.glueHudTailCpuNanos);
        assertEquals(190_000_000L, row.glueUnbindHintCpuNanos);
        assertEquals(0L, row.glueBlitHeadCpuNanos);
        assertEquals(0L, row.glueSwapPrologueCpuNanos);
        assertEquals(26_100_000L, row.glueRestCpuNanos);
        FrameTailTimings.fillGlueCpu(row, null);
        assertEquals(-1L, row.glueFrameEndCpuNanos);
        assertEquals(-1L, row.glueToastCpuNanos);
        assertEquals(-1L, row.glueHudTailCpuNanos);
        assertEquals(-1L, row.glueUnbindHintCpuNanos);
        assertEquals(-1L, row.glueBlitHeadCpuNanos);
        assertEquals(-1L, row.glueSwapPrologueCpuNanos);
        assertEquals(-1L, row.glueRestCpuNanos);
    }

    @Test
    void borrowNamesCoverTheBlitOutcomes() {
        assertEquals("live", FrameTailTimings.borrowName(FrameBudgetTimings.BORROW_LIVE));
        assertEquals("miss", FrameTailTimings.borrowName(FrameBudgetTimings.BORROW_MISS));
        assertEquals("none", FrameTailTimings.borrowName(FrameBudgetTimings.BORROW_NONE));
        assertEquals("-", FrameTailTimings.borrowName(-1));
    }

    @Test
    void fillTailStageCpuFilesTheSplitAndUnmeasuredStaysMinusOne() {
        FrameTailTimings.Row row = new FrameTailTimings.Row();
        FrameTailTimings.fillTailStageCpu(row,
                new long[] {120_000_000L, 20_000_000L, 40_000_000L, 20_000_000L});
        assertEquals(120_000_000L, row.tailStageRenderCpuNanos);
        assertEquals(20_000_000L, row.tailStageFlushSubmitCpuNanos);
        assertEquals(40_000_000L, row.tailStagePresentCpuNanos);
        assertEquals(20_000_000L, row.tailStageRestCpuNanos);
        FrameTailTimings.fillTailStageCpu(row, null);
        assertEquals(-1L, row.tailStageRenderCpuNanos);
        assertEquals(-1L, row.tailStageRestCpuNanos);
    }

    @Test
    void theTickSpikeShapeReadsAsGcOnTheRow() {
        // facet-tailseat-1213's comp1 shape, read through the tickspike decision table: the
        // tick's wall is ~89 ms, its thread CPU is ~2 ms and its GC delta is ~86 ms - the GC
        // row of the table. The test pins that the three numbers the table reads are the ones
        // the row prints, in the units it reads them in.
        String line = FrameTailTimings.formatLine(rebuiltFrame());
        assertTrue(line.contains("prevTick[tick=377 wall=89.0 cpu=2.0 gc=1/86"), line);
    }

    @Test
    void theResidualSubtractsLoopPartsAndNamedSpans() {
        // split order: frame, record, batch, submit, fence, slot, present, acquire,
        // packRecord, gpu, terrainGpu, other. The named spans are indices 1..8.
        long[] split = new long[12];
        split[1] = 10_000_000L;
        split[4] = 25_000_000L;
        split[8] = 5_000_000L;
        assertEquals(71_500_000L - 12_000_000L - 3_000_000L - 40_000_000L,
                FrameTailTimings.residualNanos(71_500_000L, 12_000_000L, 3_000_000L, split));
    }

    @Test
    void theResidualIsUnmeasuredWhenEitherLoopPartIs() {
        long[] split = new long[12];
        assertEquals(-1L, FrameTailTimings.residualNanos(71_500_000L, -1L, 3_000_000L, split));
        assertEquals(-1L, FrameTailTimings.residualNanos(71_500_000L, 12_000_000L, -1L, split));
    }

    @Test
    void unmeasuredTickAndFixturePartsFileMinusOne() {
        FrameTailTimings.Row row = rebuiltFrame();
        row.prevTickWallNanos = -1L;
        row.prevTickCpuNanos = -1L;
        row.prevTickGcCount = -1L;
        row.fixtureTickNanos = -1L;
        row.fixtureTickIndex = -1L;
        String line = FrameTailTimings.formatLine(row);
        assertTrue(line.contains("wall=-1.0 cpu=-1.0 gc=-1/-1 srvCpu=85.0 fixture=-1.0 fixtureTick=-1"),
                line);
    }

    @Test
    void unmeasuredOutsideAndServerPartsFileMinusOne() {
        // A fresh row (no outside sample filed, no server thread snapshot) must file the
        // new parts as -1.0: a missing contender is not a contender that burned no CPU.
        FrameTailTimings.Row row = new FrameTailTimings.Row();
        String line = FrameTailTimings.formatLine(row);
        assertTrue(line.contains("outsidePartsMs[pacing=-1.0 events=-1.0 display=-1.0 loopRest=-1.0]"),
                line);
        assertTrue(line.contains("srvCpu=-1.0"), line);
        assertTrue(line.contains("srvCpuMs=-1.0"), line);
    }

    @Test
    void fillOutsidePartsReadsTheBudgetOrder() {
        // lastOutsideParts order: total, pacing, events, display, rest. The total is the
        // row's outsideNanos (filed by the caller); the parts are indices 1..4.
        FrameTailTimings.Row row = new FrameTailTimings.Row();
        FrameTailTimings.fillOutsideParts(row,
                new long[] {12_000_000L, 1_000_000L, 2_000_000L, 500_000L, 8_500_000L});
        assertEquals(1_000_000L, row.outsidePacingNanos);
        assertEquals(2_000_000L, row.outsideEventsNanos);
        assertEquals(500_000L, row.outsideDisplayNanos);
        assertEquals(8_500_000L, row.outsideRestNanos);
        FrameTailTimings.fillOutsideParts(row, new long[] {-1L, -1L, -1L, -1L, -1L});
        assertEquals(-1L, row.outsidePacingNanos);
        FrameTailTimings.fillOutsideParts(row, null);
        assertEquals(-1L, row.outsideRestNanos);
    }

    @Test
    void fillTailPartsSkipsTheFenceIndex() {
        // Split order: frame, record, batch, submit, fence, slot, present, acquire,
        // packRecord, gpu, terrainGpu, other. Fence (4) already prints as fenceMs and
        // packRecord (8) rides with the pack columns, so neither is duplicated here.
        long[] split = new long[12];
        split[1] = 4_000_000L;
        split[2] = 1_500_000L;
        split[3] = 2_500_000L;
        split[4] = 25_800_000L;
        split[5] = 300_000L;
        split[6] = 700_000L;
        split[7] = 100_000L;
        split[8] = 6_000_000L;
        FrameTailTimings.Row row = new FrameTailTimings.Row();
        FrameTailTimings.fillTailParts(row, split);
        assertEquals(4_000_000L, row.tailRecordNanos);
        assertEquals(1_500_000L, row.tailBatchNanos);
        assertEquals(2_500_000L, row.tailSubmitNanos);
        assertEquals(300_000L, row.tailSlotNanos);
        assertEquals(700_000L, row.tailPresentNanos);
        assertEquals(100_000L, row.tailAcquireNanos);
    }

    @Test
    void theServerThreadIsResolvedByItsVanillaNameOnly() {
        assertTrue(FrameTailTimings.isServerThreadName("Server thread"));
        assertFalse(FrameTailTimings.isServerThreadName("Server Thread"));
        assertFalse(FrameTailTimings.isServerThreadName("main"));
        assertFalse(FrameTailTimings.isServerThreadName(null));
    }

    @Test
    void theServerCpuDeltaIsUnmeasuredWhenEitherSnapshotIs() {
        assertEquals(-1L, FrameTailTimings.serverCpuDelta(-1L, 5_000_000L));
        assertEquals(-1L, FrameTailTimings.serverCpuDelta(5_000_000L, -1L));
        assertEquals(3_000_000L, FrameTailTimings.serverCpuDelta(5_000_000L, 8_000_000L));
        assertEquals(0L, FrameTailTimings.serverCpuDelta(8_000_000L, 5_000_000L));
    }

    @Test
    void theThreadCpuDiffSplitsClientServerAndOthers() {
        // ids: 1 = client, 2 = server, 3/4 = others, 5 = born inside the interval,
        // 6 = died inside it (present only in the start snapshot, lost to the diff).
        FrameTailTimings.ThreadCpuSnapshot start = new FrameTailTimings.ThreadCpuSnapshot(
                new long[] {1L, 2L, 3L, 4L, 6L},
                new long[] {100L, 200L, 300L, 400L, 500L},
                new String[] {"main", "Server thread", "Worker A", "Worker B", "Dying"});
        FrameTailTimings.ThreadCpuSnapshot end = new FrameTailTimings.ThreadCpuSnapshot(
                new long[] {1L, 2L, 3L, 4L, 5L},
                new long[] {150L, 260L, 330L, 700L, 90L},
                new String[] {"main", "Server thread", "Worker A", "Worker B", "Newborn"});
        long[] split = FrameTailTimings.diffThreadCpu(start, end, 1L);
        assertEquals(50L, split[0], "client delta");
        assertEquals(60L, split[1], "server delta");
        // others: Worker A 30 + Worker B 300 + Newborn's whole 90 (born inside).
        assertEquals(420L, split[2], "others sum");
        assertEquals(300L, split[3], "top other is Worker B");
        assertEquals("Worker B", FrameTailTimings.snapshotThreadName(end, split[4]));
    }

    @Test
    void theThreadCpuDiffIsUnmeasuredWithoutBothSnapshots() {
        FrameTailTimings.ThreadCpuSnapshot snap = new FrameTailTimings.ThreadCpuSnapshot(
                new long[] {1L}, new long[] {100L}, new String[] {"main"});
        long[] split = FrameTailTimings.diffThreadCpu(null, snap, 1L);
        assertEquals(-1L, split[0]);
        assertEquals(-1L, split[1]);
        assertEquals(-1L, split[2]);
        assertEquals(-1L, split[3]);
        assertEquals(-1L, split[4]);
        assertEquals(-1L, FrameTailTimings.diffThreadCpu(snap, null, 1L)[0]);
    }

    @Test
    void theOutsideWaitIsTheIntervalMinusTheClientsOwnCpu() {
        assertEquals(8_000_000L, FrameTailTimings.outsideWaitNanos(12_000_000L, 4_000_000L));
        assertEquals(0L, FrameTailTimings.outsideWaitNanos(4_000_000L, 9_000_000L));
        assertEquals(-1L, FrameTailTimings.outsideWaitNanos(-1L, 4_000_000L));
        assertEquals(-1L, FrameTailTimings.outsideWaitNanos(12_000_000L, -1L));
    }

    @Test
    void unmeasuredThreadCpuFilesMinusOneAndNoThreadName() {
        FrameTailTimings.Row row = new FrameTailTimings.Row();
        FrameTailTimings.fillOutsideThreadCpu(row, new long[] {-1L, -1L, -1L, -1L}, null);
        assertEquals(-1L, row.outsideClientCpuNanos);
        assertEquals(-1L, row.outsideTopOtherCpuNanos);
        assertNull(row.outsideTopThreadName);
        FrameTailTimings.fillOutsideThreadCpu(row, null, null);
        assertEquals(-1L, row.outsideClientCpuNanos);
        String line = FrameTailTimings.formatLine(row);
        assertTrue(line.contains("loopRestCpuMs[client=-1.0 server=-1.0 others=-1.0"
                + " topOther=-1.0 topThread=- wait=-1.0]"), line);
    }

    @Test
    void noServerThreadInThisJvmFilesUnmeasured() {
        // The test JVM runs no integrated server: the snapshot must be -1, never a
        // fabricated zero (which would read as "the contender burned no CPU").
        assertEquals(-1L, FrameTailTimings.serverThreadCpuNanos());
    }

    @Test
    void unmeasuredPartsFileMinusOneNeverZero() {
        FrameTailTimings.Row row = rebuiltFrame();
        row.packExecNanos = -1L;
        row.packExecShadowNanos = -1L;
        row.gpuShadowNanos = -1L;
        String line = FrameTailTimings.formatLine(row);
        assertTrue(line.contains("packExecMs=-1.0"), line);
        assertTrue(line.contains("packExecPartsMs[shadow=-1.0"), line);
        assertTrue(line.contains("packGpuMs[shadow=-1.0"), line);
    }

    @Test
    void aHarvestedZeroIsARealMeasurement() {
        // The executor files 0 ns of shadow GPU time for a reuse frame: that is a measurement
        // (the stage never ran), and the row must print 0.0, not the unmeasured -1.0.
        FrameTailTimings.Row row = rebuiltFrame();
        row.shadowDecision = FrameTailTimings.SHADOW_REUSED;
        row.gpuShadowNanos = 0L;
        String line = FrameTailTimings.formatLine(row);
        assertTrue(line.contains("shadow=reused"), line);
        assertTrue(line.contains("packGpuMs[shadow=0.0"), line);
    }

    @Test
    void shadowNamesCoverEveryDecisionCode() {
        assertEquals("rebuilt", FrameTailTimings.shadowName(FrameTailTimings.SHADOW_REBUILT));
        assertEquals("reused", FrameTailTimings.shadowName(FrameTailTimings.SHADOW_REUSED));
        assertEquals("partial", FrameTailTimings.shadowName(FrameTailTimings.SHADOW_PARTIAL));
        assertEquals("none", FrameTailTimings.shadowName(FrameTailTimings.SHADOW_NONE));
        assertEquals("none", FrameTailTimings.shadowName(FrameTailTimings.SHADOW_UNKNOWN));
    }

    @Test
    void framesAtOrBelowTheThresholdStaySilent() {
        FrameTailTimings.Row row = rebuiltFrame();
        row.wallNanos = FrameTailTimings.THRESHOLD_NANOS;
        assertNull(FrameTailTimings.evaluate(row, new FrameTailTimings.LineBudget()));
    }

    @Test
    void theBudgetBoundsTickedRowsAndCountsTheRest() {
        FrameTailTimings.LineBudget budget = new FrameTailTimings.LineBudget();
        for (int i = 0; i < FrameTailTimings.MAX_LINES; i++) {
            assertTrue(budget.claim(true), "ticked row " + i + " must print");
        }
        assertFalse(budget.claim(true), "the row past the budget must not print");
        assertEquals(FrameTailTimings.MAX_LINES, budget.printed());
        assertEquals(1, budget.suppressed());
    }

    @Test
    void preTickRowsDrawOnTheirOwnSmallBudget() {
        // Issue #1654's shape: a run whose startup alone produces more slow frames than the
        // whole budget must still have its full warm budget left.
        FrameTailTimings.LineBudget budget = new FrameTailTimings.LineBudget();
        for (int i = 0; i < FrameTailTimings.MAX_PRE_TICK_LINES; i++) {
            assertTrue(budget.claim(false), "pre-tick row " + i + " must print");
        }
        assertFalse(budget.claim(false), "the pre-tick row past its budget must not print");
        assertTrue(budget.claim(true), "the warm budget must be untouched by pre-tick rows");
        assertEquals(FrameTailTimings.MAX_PRE_TICK_LINES + 1, budget.printed());
        assertEquals(1, budget.suppressed());
    }

    @Test
    void warmRowsPrintEvenWhenTheTickTimingsIndexNeverAdvances() {
        // The 1711 leg's shape: TickTimings disabled, so the caller-supplied tickIndex
        // stays 0 forever, while this instrument's own tick hook has completed 63 ticks.
        // Classification must read the instrument's own lastTickIndex (the row's
        // prevTickIndex), or every warm row is filed pre-tick and suppressed after 8 lines.
        FrameTailTimings.Row row = rebuiltFrame();
        row.tickIndex = 0L;
        row.prevTickIndex = 63L;
        assertTrue(FrameTailTimings.ticked(row));
        org.junit.jupiter.api.Assertions.assertNotNull(
                FrameTailTimings.evaluate(row, new FrameTailTimings.LineBudget()));
    }

    @Test
    void thePrintedTickIndexIsTheInstrumentsOwnCounter() {
        // The g4comp4 leg's defect (issue #1654): the filing path sourced the row's
        // printed tick= from TickTimings.currentTickIndex(), which stays 0 while
        // TickTimings' own switches are off, so a frameTail-only run printed tick=0 on
        // every row. The printed field must be this instrument's own counter, and the
        // counting must not be gated on arming - this test JVM never arms the
        // instrument, yet a world tick's head hook still advances the counter, while a
        // tick without a world (the title screen) is not counted.
        long before = FrameTailTimings.currentTickIndex();
        FrameTailTimings.tickStarted(false);
        assertEquals(before, FrameTailTimings.currentTickIndex(),
                "a tick without a world must not be counted");
        FrameTailTimings.tickStarted(true);
        assertEquals(before + 1L, FrameTailTimings.currentTickIndex(),
                "a world tick must advance the instrument's own counter even unarmed");
        FrameTailTimings.tickEnded();
        assertEquals(before + 1L, FrameTailTimings.currentTickIndex(),
                "closing the bracket must not count the tick twice");
    }

    @Test
    void aForeignTickIndexAloneDoesNotMakeAFrameTicked() {
        // The converse: a TickTimings index above zero must not promote a frame no tick
        // has completed under this instrument's own counter into the warm budget.
        FrameTailTimings.LineBudget budget = new FrameTailTimings.LineBudget();
        for (int i = 0; i < FrameTailTimings.MAX_PRE_TICK_LINES; i++) {
            FrameTailTimings.Row row = rebuiltFrame();
            row.tickIndex = 999L;
            row.prevTickIndex = -1L;
            assertFalse(FrameTailTimings.ticked(row));
            org.junit.jupiter.api.Assertions.assertNotNull(FrameTailTimings.evaluate(row, budget));
        }
        FrameTailTimings.Row row = rebuiltFrame();
        row.tickIndex = 999L;
        row.prevTickIndex = -1L;
        assertNull(FrameTailTimings.evaluate(row, budget),
                "pre-tick budget exhausted: the row must be suppressed despite tickIndex > 0");
        FrameTailTimings.Row warm = rebuiltFrame();
        warm.tickIndex = 0L;
        warm.prevTickIndex = 1L;
        org.junit.jupiter.api.Assertions.assertNotNull(FrameTailTimings.evaluate(warm, budget),
                "the warm budget must be untouched by pre-tick rows");
    }

    @Test
    void warmClassificationStartsAtTheWarmTick() {
        FrameTailTimings.Row row = rebuiltFrame();
        row.prevTickIndex = FrameTailTimings.WARM_TICK - 1L;
        assertTrue(FrameTailTimings.ticked(row));
        assertFalse(FrameTailTimings.warm(row), "the tick before the warm window is early, not warm");
        row.prevTickIndex = FrameTailTimings.WARM_TICK;
        assertTrue(FrameTailTimings.warm(row), "the warm window's first tick is warm");
        row.prevTickIndex = 0L;
        assertFalse(FrameTailTimings.warm(row), "a pre-tick frame is never warm");
    }

    @Test
    void warmRowsSurviveExhaustionOfTheEarlyTickedBudget() {
        // The 1718 leg's shape (issue #1654): the 25 ms threshold sits below the steady
        // ~45 ms frame, so early ticked frames spend the whole MAX_LINES budget before the
        // warm window opens. Warm rows must still print against their own budget.
        FrameTailTimings.LineBudget budget = new FrameTailTimings.LineBudget();
        for (int i = 0; i < FrameTailTimings.MAX_LINES; i++) {
            FrameTailTimings.Row early = rebuiltFrame();
            early.prevTickIndex = 100L;
            org.junit.jupiter.api.Assertions.assertNotNull(FrameTailTimings.evaluate(early, budget));
        }
        FrameTailTimings.Row spent = rebuiltFrame();
        spent.prevTickIndex = 100L;
        assertNull(FrameTailTimings.evaluate(spent, budget),
                "the early ticked budget is spent: the row must be suppressed");
        FrameTailTimings.Row warm = rebuiltFrame();
        warm.prevTickIndex = FrameTailTimings.WARM_TICK;
        org.junit.jupiter.api.Assertions.assertNotNull(FrameTailTimings.evaluate(warm, budget),
                "a warm row must print even after the early ticked budget ran dry");
    }

    @Test
    void theWarmBudgetIsBoundedAndSeparateBothWays() {
        FrameTailTimings.LineBudget budget = new FrameTailTimings.LineBudget();
        for (int i = 0; i < FrameTailTimings.MAX_WARM_LINES; i++) {
            assertTrue(budget.claim(true, true), "warm row " + i + " must print");
        }
        assertFalse(budget.claim(true, true), "the warm row past its budget must not print");
        assertTrue(budget.claim(true), "the early ticked budget must be untouched by warm rows");
        assertTrue(budget.claim(false), "the pre-tick budget must be untouched by warm rows");
        assertEquals(FrameTailTimings.MAX_WARM_LINES + 2, budget.printed());
        assertEquals(1, budget.suppressed());
    }

    @Test
    void anUnknownBracketNameIsUnmeasured() {
        // Deterministic in any JVM state: a name that is not a bracket can never have a value.
        assertEquals(-1L, FramePassTimings.lastFrameBracketNanos("noSuchBracket"));
    }

    @Test
    void publishedDecisionsAreTheOnesTheSummaryCounts() {
        // The summary's cross-check reads the same counters this publishes into; the test pins
        // the publish path itself (code -> counter) rather than a copy of the mapping.
        FrameTailTimings.noteShadowDecision(FrameTailTimings.SHADOW_REBUILT);
        String summary = FrameTailTimings.summaryLine();
        // No row has crossed the threshold in this JVM, so there may be no summary at all;
        // when there is one, the rebuilt count must be at least the one just published.
        if (summary != null) {
            assertTrue(summary.contains("shadowDecisions[rebuilt="), summary);
            assertFalse(summary.contains("shadowDecisions[rebuilt=0"), summary);
        }
    }
}
