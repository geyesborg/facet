package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryUtil;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The parts of the font batch's CPU contract that only the standalone check pinned (QUEUE 640).
 * <p>
 * {@code scripts/cpu-contract/FontBatchContractCheck.java} guarded the whole batch, but most of it has since
 * grown JUnit cover of its own - retention and the refused-run retry in {@link FontRunRetentionTest}, the
 * retained-offer order in {@link FontBatchRetainedOrderTest}, the flush placement in
 * {@link FontBatchFlushOrderTest}, the atlas aggregation in {@link FontAtlasAggregationTest}. What remained
 * check-only, and lives here now, is:
 * <ul>
 *   <li>the verification summary's field names and their order - that string is quoted by past acceptances and
 *   compared byte for byte, so a new counter may not appear in it;</li>
 *   <li>the run key's target witness - a run cannot span a switch between render targets, and each submitted run
 *   names the target it was appended under;</li>
 *   <li>the draw-state witness - a run held across a change of the state the owner's batch path reads at submit
 *   time (depth test/write, blend, cull, colour mask, scissor) is closed, not drawn under the state of its
 *   submission.</li>
 * </ul>
 * The standalone check retired when this landed; its recipe had rotted (it named a single-file compile against a
 * FontBatch that has since grown {@code FontAtlasRemap}/{@code VulkanCullState} dependencies and an LWJGL split
 * it did not know about).
 */
class FontBatchContractTest {

    private static final int STRIDE = 24;
    private static final int FORMAT_ID = 2;
    private static final int DRAW_MODE = org.lwjgl.opengl.GL11.GL_TRIANGLE_STRIP;
    private static final int VERTICES = 4;

    private static final float[] IDENTITY = {
            1.0F, 0.0F, 0.0F, 0.0F,
            0.0F, 1.0F, 0.0F, 0.0F,
            0.0F, 0.0F, 1.0F, 0.0F,
            0.0F, 0.0F, 0.0F, 1.0F,
    };

    /** The matrix a refresh installs: a translation the identity does not have, so a run carrying it is told apart. */
    private static final float[] REFRESHED = {
            1.0F, 0.0F, 0.0F, 0.0F,
            0.0F, 1.0F, 0.0F, 0.0F,
            0.0F, 0.0F, 1.0F, 0.0F,
            303.0F, 70.0F, 0.0F, 1.0F,
    };

    /** The state view the batch reads, with the values the witness tests move. */
    private static final class State implements FontBatch.FontRunState {
        long targetIdentity = 1L;
        boolean depthTest = true;
        boolean depthWrite = true;
        boolean blend = true;
        boolean cull;
        int colorMask = 0xF;
        long scissorKey;
        boolean matricesDirty;
        boolean refreshClearsDirty = true;
        int refreshes;
        float[] modelView = IDENTITY;

        @Override public boolean stalled() { return false; }
        @Override public boolean matricesDirty() { return this.matricesDirty; }
        @Override public void refreshMatrices() {
            this.refreshes++;
            if (this.refreshClearsDirty) {
                this.matricesDirty = false;
                this.modelView = REFRESHED;
            }
        }
        @Override public boolean mainTarget() { return true; }
        @Override public long targetIdentity() { return this.targetIdentity; }
        @Override public boolean texture2dEnabled() { return true; }
        @Override public int boundTextureName() { return 42; }
        @Override public int whiteTextureId() { return 7; }
        @Override public float colorRed() { return 1.0F; }
        @Override public float colorGreen() { return 1.0F; }
        @Override public float colorBlue() { return 1.0F; }
        @Override public float colorAlpha() { return 1.0F; }
        @Override public boolean alphaTestEnabled() { return false; }
        @Override public float alphaFuncReference() { return 0.0F; }
        @Override public float[] projection() { return IDENTITY; }
        @Override public float[] modelView() { return this.modelView; }
        @Override public boolean depthTestEnabled() { return this.depthTest; }
        @Override public boolean depthWriteEnabled() { return this.depthWrite; }
        @Override public boolean blendEnabled() { return this.blend; }
        @Override public boolean cullEnabled() { return this.cull; }
        @Override public int colorMask() { return this.colorMask; }
        @Override public long scissorKey() { return this.scissorKey; }
    }

    /** Records the target each offered run names, in offer order. */
    private static final class Sink implements FontBatch.RunSink {
        final List<Long> targets = new ArrayList<>();

        @Override public boolean submit(FontBatch.Run run) {
            this.targets.add(Long.valueOf(run.targetIdentity));
            return true;
        }
    }

    private static long field(String summary, String key) {
        for (String part : summary.split(" ")) {
            int equals = part.indexOf('=');
            if (equals > 0 && part.substring(0, equals).equals(key)) {
                return Long.parseLong(part.substring(equals + 1));
            }
        }
        throw new AssertionError("no field " + key + " in " + summary);
    }

    private static boolean append(FontBatch batch, long address) {
        return batch.facet$fontAppend(null, STRIDE, FORMAT_ID, address, VERTICES, DRAW_MODE);
    }

    /** Fills {@code buffer} with a byte pattern and returns its native address. */
    private static long filledAddress(java.nio.ByteBuffer buffer) {
        long address = MemoryUtil.memAddress(buffer);
        for (int i = 0; i < VERTICES * STRIDE; i++) {
            MemoryUtil.memPutByte(address + i, (byte) (i * 7 + 3));
        }
        return address;
    }

    @Test
    void mappedRunKeepsStripBytesThroughRefusalAndReleasesItsSlice() {
        FontBatch batch = new FontBatch();
        batch.facet$setFontRunState(new State());
        java.nio.ByteBuffer source = MemoryUtil.memAlloc(VERTICES * STRIDE);
        java.nio.ByteBuffer mapped = MemoryUtil.memAlloc(1024);
        List<Boolean> closed = new ArrayList<>();
        List<byte[]> offers = new ArrayList<>();
        batch.setRunAllocator((capacity, stride) -> new FontBatch.MappedRun() {
            @Override public long address() { return MemoryUtil.memAddress(mapped); }
            @Override public int capacity() { return mapped.capacity(); }
            @Override public void close() { closed.add(true); }
        });
        batch.facet$setFontRunSink(run -> {
            byte[] offered = new byte[run.vertexCount * STRIDE];
            MemoryUtil.memByteBuffer(run.address, offered.length).get(offered);
            offers.add(offered);
            if (offers.size() == 1) {
                assertEquals(MemoryUtil.memAddress(mapped), run.address);
                assertTrue(closed.isEmpty());
                return false;
            }
            assertEquals(List.of(true), closed);
            return true;
        });
        try {
            long address = filledAddress(source);
            assertTrue(append(batch, address));
            assertTrue(append(batch, address));
            batch.facet$flushPendingFontBatch("boundary");
            assertEquals(List.of(true), closed);
            MemoryUtil.memSet(MemoryUtil.memAddress(mapped), 0, mapped.capacity());
            batch.facet$flushPendingFontBatch("boundary");

            assertEquals(2, offers.size());
            byte[] expected = new byte[10 * STRIDE];
            source.get(0, expected, 0, 4 * STRIDE);
            source.get(3 * STRIDE, expected, 4 * STRIDE, STRIDE);
            source.get(0, expected, 5 * STRIDE, STRIDE);
            source.get(0, expected, 6 * STRIDE, 4 * STRIDE);
            org.junit.jupiter.api.Assertions.assertArrayEquals(expected, offers.get(0));
            org.junit.jupiter.api.Assertions.assertArrayEquals(expected, offers.get(1));
        } finally {
            batch.close();
            MemoryUtil.memFree(mapped);
            MemoryUtil.memFree(source);
        }
    }

    /**
     * Issue #1724: a segment appended while the mirror's matrices are dirty - the splash's shadow pass, the
     * first string drawn under a freshly installed transform - refreshes the matrices and joins the coalesced
     * run under them, instead of being refused onto the direct submission path its foreground twin never
     * takes. The run the sink receives must carry the refreshed matrix, not the stale one the mirror held
     * before the refresh.
     */
    @Test
    void anAppendUnderDirtyMatricesRefreshesAndJoinsTheRunUnderTheRefreshedMatrices() {
        FontBatch batch = new FontBatch();
        State state = new State();
        state.matricesDirty = true;
        List<FontBatch.Run> runs = new ArrayList<>();
        batch.facet$setFontRunState(state);
        batch.facet$setFontRunSink(run -> {
            runs.add(run);
            return true;
        });
        java.nio.ByteBuffer buffer = MemoryUtil.memAlloc(VERTICES * STRIDE);
        try {
            long address = filledAddress(buffer);
            assertTrue(append(batch, address),
                    "the append under dirty matrices is taken after the refresh");
            assertEquals(1, state.refreshes, "the append refreshed the matrices once");
            batch.facet$flushPendingFontBatch("boundary");
            assertEquals(1, runs.size(), "the segment went out as one coalesced run");
            org.junit.jupiter.api.Assertions.assertArrayEquals(REFRESHED, runs.get(0).modelView,
                    "the run carries the refreshed matrices it was appended under");
        } finally {
            MemoryUtil.memFree(buffer);
        }
    }

    /**
     * The other half of the same contract: a view whose refresh cannot capture (the matrices stay dirty)
     * still refuses, so the segment falls back to the normal path exactly as it did before the refresh
     * existed - the refresh widens the run's route, it does not weaken the stale-matrix invariant.
     */
    @Test
    void anAppendStillRefusesWhenTheRefreshLeavesTheMatricesDirty() {
        FontBatch batch = new FontBatch();
        State state = new State();
        state.matricesDirty = true;
        state.refreshClearsDirty = false;
        batch.facet$setFontRunState(state);
        batch.facet$setFontRunSink(new Sink());
        java.nio.ByteBuffer buffer = MemoryUtil.memAlloc(VERTICES * STRIDE);
        try {
            long address = filledAddress(buffer);
            assertFalse(append(batch, address),
                    "still dirty after the refresh: the append refuses and the caller falls back");
            assertEquals(1, state.refreshes, "the refresh was attempted before the refusal");
            assertEquals(0L, field(batch.facet$fontBatchSummary(), "fontRunsStarted"),
                    "no run was started for the refused segment");
        } finally {
            MemoryUtil.memFree(buffer);
        }
    }

    /**
     * Perf seat 45 (#1822): the per-append {@code System.nanoTime()} pair only fed the summary's
     * {@code appendMillis} census field, so it sits behind the {@code facet.fontAppend.timing}
     * probe token (off by default, the {@code PacketCost}/{@code AppendCensus} shape) instead of
     * taxing every glyph quad in default play. Unarmed, appends still land and the field reads 0;
     * the summary's keys and order are pinned by the neighbouring test either way.
     */
    @Test
    void appendsLandAndAppendMillisStaysZeroWhileTimingIsUnarmed() {
        FontBatch batch = new FontBatch();
        batch.facet$setFontRunState(new State());
        batch.facet$setFontRunSink(new Sink());
        java.nio.ByteBuffer buffer = MemoryUtil.memAlloc(VERTICES * STRIDE);
        try {
            long address = filledAddress(buffer);
            for (int i = 0; i < 64; i++) {
                assertTrue(append(batch, address), "append " + i + " is taken");
            }
            String summary = batch.facet$fontBatchSummary();
            assertEquals(64L, field(summary, "fontQuadsAppended"), "every quad landed: " + summary);
            assertEquals(0L, field(summary, "appendMillis"),
                    "no clock pair runs while facet.fontAppend.timing is unarmed: " + summary);
        } finally {
            MemoryUtil.memFree(buffer);
        }
    }

    @Test
    void theSummaryFieldNamesAndOrderArePinned() {
        String summary = new FontBatch().facet$fontBatchSummary();
        String[] tokens = summary.split(" ");
        String[] keys = new String[tokens.length];
        for (int i = 0; i < tokens.length; i++) {
            keys[i] = tokens[i].substring(0, tokens[i].indexOf('='));
        }
        assertEquals("[fontRunsStarted, fontQuadsAppended, fontStripSeparators, flushedIntervening, flushedBoundary,"
                        + " flushedStateChange, appendMillis]",
                Arrays.toString(keys), "summary keys are unchanged and in order");
        assertFalse(summary.contains("retained"), "retention counters stay out of that string");
        assertFalse(summary.contains("fontDrawStateFlushes"), "the draw-state counter stays out of that string");
    }

    @Test
    void aRunDoesNotSpanATargetSwitch() {
        FontBatch batch = new FontBatch();
        State state = new State();
        Sink sink = new Sink();
        batch.facet$setFontRunState(state);
        batch.facet$setFontRunSink(sink);
        java.nio.ByteBuffer buffer = MemoryUtil.memAlloc(VERTICES * STRIDE);
        try {
            long address = filledAddress(buffer);
            assertTrue(append(batch, address), "the append for target 1 is taken");
            state.targetIdentity = 2L;
            assertTrue(append(batch, address), "the append for target 2 is taken");
            assertEquals(2L, field(batch.facet$fontBatchSummary(), "fontRunsStarted"),
                    "the target switch closed the target-1 run and started a new one");
            batch.facet$flushPendingFontBatch("boundary");
            assertEquals(Arrays.asList(1L, 2L), sink.targets,
                    "each run goes out separately and names the target it was appended under");
        } finally {
            MemoryUtil.memFree(buffer);
        }
    }

    /**
     * Appends one quad, changes exactly one draw-state field, appends another, and requires the change to have
     * closed the first run: two runs started, and the draw-state census counted the close. A run still open across
     * the change would be submitted under the state of its second quad - the defect this witness exists for.
     */
    private static void assertDrawStateChangeClosesTheRun(String field, java.util.function.Consumer<State> change) {
        FontBatch batch = new FontBatch();
        State state = new State();
        Sink sink = new Sink();
        batch.facet$setFontRunState(state);
        batch.facet$setFontRunSink(sink);
        java.nio.ByteBuffer buffer = MemoryUtil.memAlloc(VERTICES * STRIDE);
        try {
            long address = filledAddress(buffer);
            assertTrue(append(batch, address), field + ": the first append is taken");
            change.accept(state);
            assertTrue(append(batch, address), field + ": the second append is taken");
            assertEquals(2L, field(batch.facet$fontBatchSummary(), "fontRunsStarted"),
                    field + ": the change closed the first run");
            assertEquals(1L, field(batch.facet$fontStateSummary(), "fontDrawStateFlushes"),
                    field + ": the close is attributed to the draw state");
        } finally {
            MemoryUtil.memFree(buffer);
        }
    }

    @Test
    void aDepthTestChangeClosesTheRun() {
        assertDrawStateChangeClosesTheRun("depthTest", state -> state.depthTest = false);
    }

    @Test
    void aDepthWriteChangeClosesTheRun() {
        assertDrawStateChangeClosesTheRun("depthWrite", state -> state.depthWrite = false);
    }

    @Test
    void aBlendChangeClosesTheRun() {
        assertDrawStateChangeClosesTheRun("blend", state -> state.blend = false);
    }

    @Test
    void aCullChangeClosesTheRun() {
        assertDrawStateChangeClosesTheRun("cull", state -> state.cull = true);
    }

    @Test
    void aColourMaskChangeClosesTheRun() {
        assertDrawStateChangeClosesTheRun("colorMask", state -> state.colorMask = 0x7);
    }

    @Test
    void aScissorChangeClosesTheRun() {
        assertDrawStateChangeClosesTheRun("scissor", state -> state.scissorKey = 0x0001000200030004L);
    }
}
