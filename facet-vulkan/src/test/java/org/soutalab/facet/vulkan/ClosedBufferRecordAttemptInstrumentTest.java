package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.soutalab.facet.vulkan.terrain.lane1.Lane1TerrainFrontend;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The R-111 / R-120 / R-101 contracts after the Neon window's ruling (Q12): record attempts
 * against a non-recording command buffer are stopped at guarded seats and counted in-process
 * (the validation messages for the {@code commandBuffer-recording} family name neither the
 * buffer nor the frame, so the VUID census could not separate never-begun from already-ended
 * statically).
 * <p>
 * Execution tests exercise the real production classes ({@link Lane2ImmediateRecorder},
 * {@link FrameCoordinator}, {@link VulkanCommandBufferState}, {@link BackendDiagnostics}):
 * <ul>
 *   <li>{@code facet$frameBufferRecording()} reads {@code commandState.recording()}, never
 *   {@code frameBufferOpen}.</li>
 *   <li>{@code facet$beginNamedPassTimestamp()} and {@code facet$closeNamedPassTimestamp(int, String)}
 *   refuse non-recording attempts, count totals and fixed-stage names, consume no slots, and
 *   discard pairs unregistered.</li>
 *   <li>{@code facet$beginPackPassTimestamp()} and {@code facet$closePackPassTimestamp(int, boolean)}
 *   enforce the same R-120 guard without writing, registering, or advancing slots.</li>
 *   <li>{@code FrameCoordinator.facet$recordHiZBuild()} refuses non-recording attempts and
 *   increments {@code hizClosedAttempts} before touching {@code owner.lane1}.</li>
 *   <li>{@code FrameCoordinator.facet$finishFrameBuffer()} resets {@code commandState} and
 *   clears {@code frameBufferOpen} together on the stalled path.</li>
 *   <li>{@code BackendDiagnostics.verificationSummary()} prints every R-111 counter key and
 *   the last-attempt tuple from live {@link Lane2ImmediateRecorder} state.</li>
 * </ul>
 * Three minimal structural exceptions remain per {@code docs/test-contracts.md} where CPU
 * execution cannot reach the guarded seat:
 * <ol>
 *   <li>The cull entry seat inside {@code VulkanBackendAdapter} (requires a full terrain draw
 *   invocation with a live {@code VkDevice}).</li>
 *   <li>{@code gpuMark} and {@code recordFrameEndTimestamp} in {@code FrameCoordinator} (both
 *   early-return behind {@code private static final boolean GpuPassTimingReport.ENABLED}, which
 *   is {@code false} in the default test JVM).</li>
 *   <li>The live-path {@code facet$recordHiZBuild() -> commandState.end() -> frameBufferOpen = false}
 *   ordering in {@code facet$finishFrameBuffer()} (the live path invokes {@code vkEndCommandBuffer}
 *   on a native {@code VkCommandBuffer}).</li>
 * </ol>
 */
class ClosedBufferRecordAttemptInstrumentTest {

    private static final String ROOT = "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/";
    private static final String ADAPTER = ROOT + "VulkanBackendAdapter.java";
    private static final String COORDINATOR = ROOT + "FrameCoordinator.java";

    private record Harness(
            BackendDiagnostics reports,
            FrameCoordinator frame,
            Lane2ImmediateRecorder funnel,
            VulkanBackendAdapter owner) {
    }

    private static void setField(Object target, String name, Object value) throws ReflectiveOperationException {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private static Harness newHarness() {
        try {
            VulkanContext context = TestInstances.allocate(VulkanContext.class);
            setField(context, "submitReasons", new java.util.LinkedHashMap<String, Integer>());
            setField(context, "retiredSlabBuffers", new java.util.ArrayList<>());
            setField(context, "deviceLocalSlabsByType", new java.util.HashMap<>());
            setField(context, "hostVisibleSlabsByType", new java.util.HashMap<>());
            setField(context, "deviceLocalImageSlabsByType", new java.util.HashMap<>());
            setField(context, "frameTargetImageSlabsByType", new java.util.HashMap<>());
            setField(context, "flushBatchedSubmitCallers", new long[VulkanContext.FlushSubmitCaller.values().length]);
            setField(context, "uploadBytesByKind", new long[2]);
            setField(context, "uploadCopiesByKind", new long[2]);
            setField(context, "pendingUploads", new java.util.ArrayList<>());
            setField(context, "pendingBatchedSubmits", new java.util.ArrayList<>());

            BackendDiagnostics reports = new BackendDiagnostics();
            FrameCoordinator frame = new FrameCoordinator(context, reports);
            Lane2ImmediateRecorder funnel = new Lane2ImmediateRecorder(context, frame, reports);
            PresentSwapchain present = new PresentSwapchain(frame, funnel);
            VulkanBackendAdapter owner = TestInstances.allocate(VulkanBackendAdapter.class);
            setField(owner, "modelGeometry", new ModelGeometryCache());
            CopyReadSide copyReadSide = new CopyReadSide(frame, funnel, present);
            setField(owner, "textureCopyService", copyReadSide.textureCopyService);
            funnel.modelStats = new ModelStatistics(owner.modelGeometry);
            frame.funnel = funnel;
            frame.presentSwapchain = present;
            frame.owner = owner;
            frame.commandBuffer = TestInstances.allocate(VkCommandBuffer.class);
            frame.commandState = new VulkanCommandBufferState(0L);
            funnel.presentSwapchain = present;
            funnel.owner = owner;
            present.seatOwner = owner;
            reports.bind(frame, funnel, present, owner);
            return new Harness(reports, frame, funnel, owner);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String read(String repoRelative) throws IOException {
        return Files.readString(findRepoFile(repoRelative)).replace("\r\n", "\n");
    }

    /** The body of one method: from its signature to the method-closing brace line after it. */
    private static String methodBody(String source, String signature) {
        int start = source.indexOf(signature);
        assertTrue(start >= 0, "the method exists: " + signature);
        int end = source.indexOf("\n    }\n", start);
        assertTrue(end > start, "the method body closes: " + signature);
        return source.substring(start, end);
    }

    // ---- Execution tests ----------------------------------------------------

    @Test
    @DisplayName("R-111: the span-writer begin counts a non-recording attempt and returns -1 before any slot or write")
    void beginCountsClosedAttempt() {
        Harness h = newHarness();
        h.frame.timestampPool = 1L;
        h.frame.timestampsUsable = true;
        // Leave commandBuffer null so any unguarded vkCmdWriteTimestamp would fail immediately.
        h.frame.commandBuffer = null;
        h.frame.commandState = new VulkanCommandBufferState(0L); // INITIAL (never begun)

        int slotInitial = h.funnel.facet$beginNamedPassTimestamp();
        assertEquals(-1, slotInitial, "never-begun buffer returns the unusable handle -1");
        assertEquals(1L, h.funnel.tsClosedBeginAttempts, "closed begin attempt is counted");
        assertEquals(0, h.funnel.timestampSlots, "no timestamp slot is consumed on the guard path");
        assertEquals("begin", h.funnel.tsClosedLastSite, "last attempt site records begin");
        assertFalse(h.funnel.tsClosedLastCmdRecording, "last attempt saw non-recording state");

        // Already-ended buffer also refuses, increments, and consumes no slot.
        h.frame.commandState.begin();
        h.frame.commandState.end();
        int slotEnded = h.funnel.facet$beginNamedPassTimestamp();
        assertEquals(-1, slotEnded, "already-ended buffer returns -1");
        assertEquals(2L, h.funnel.tsClosedBeginAttempts, "second closed begin attempt is counted");
        assertEquals(0, h.funnel.timestampSlots, "still no slot consumed");
    }

    @Test
    @DisplayName("R-111: the span-writer close counts a non-recording attempt in total and by fixed-stage name, and discards the pair")
    void closeCountsClosedAttemptByName() {
        Harness h = newHarness();
        h.frame.commandBuffer = null;
        h.frame.commandState = new VulkanCommandBufferState(0L); // not recording

        // Negative slot is a no-op (does not count as a closed attempt).
        h.funnel.facet$closeNamedPassTimestamp(-1, "S1_cull_lightgrid");
        assertEquals(0L, h.funnel.tsClosedCloseAttempts, "negative slot is a no-op");

        h.funnel.facet$closeNamedPassTimestamp(0, "S1_cull_lightgrid");
        h.funnel.facet$closeNamedPassTimestamp(1, "S3_hiz");
        h.funnel.facet$closeNamedPassTimestamp(2, "lane1_solid");

        assertEquals(3L, h.funnel.tsClosedCloseAttempts, "all three closed closes are counted");
        assertEquals(1L, h.funnel.tsClosedCloseCullAttempts, "S1_cull_lightgrid files under cull count");
        assertEquals(1L, h.funnel.tsClosedCloseHizAttempts, "S3_hiz files under hiz count");
        assertTrue(h.frame.timestampPasses.isEmpty(),
                "discarded pairs must stay unregistered so readback never sees a half-written slot");
        assertEquals("lane1_solid", h.funnel.tsClosedLastSite, "last closed site tracks the stage name");
    }

    @Test
    @DisplayName("R-111: the HiZ entry seat guards on commandState.recording() ahead of owner.lane1")
    void hizEntrySeatCountsClosedAttempt() throws ReflectiveOperationException {
        Harness h = newHarness();
        h.funnel.frameTarget = TestInstances.allocate(GllessFrameTarget.class);
        h.owner.lane1 = TestInstances.allocate(Lane1TerrainFrontend.class);
        h.frame.gpuStalled = false;
        h.frame.commandState = new VulkanCommandBufferState(0L); // not recording

        h.frame.facet$recordHiZBuild();

        assertEquals(1L, h.funnel.hizClosedAttempts,
                "HiZ entry must count a non-recording attempt and bail ahead of recordHiZBuild");
        assertEquals("hiz", h.funnel.tsClosedLastSite, "last closed attempt site records hiz");
    }

    @Test
    @DisplayName("R-111: the counters are package-private on the funnel and every key prints live values on FACET_VERIFY")
    void countersDeclaredAndPrinted() {
        Harness h = newHarness();
        h.funnel.tsClosedBeginAttempts = 2L;
        h.funnel.tsClosedCloseAttempts = 5L;
        h.funnel.tsClosedCloseCullAttempts = 3L;
        h.funnel.tsClosedCloseHizAttempts = 1L;
        h.funnel.cullClosedAttempts = 4L;
        h.funnel.hizClosedAttempts = 6L;
        h.funnel.timestampClosedAttempts = 7L;
        h.frame.frameId = 42L;
        h.funnel.facet$noteClosedRecordAttempt("S1_cull_lightgrid");

        String summary = h.reports.verificationSummary();

        assertTrue(summary.contains(" tsClosedAttempts=7 "),
                "VERIFY prints the span-writer attempt total (begin + close): " + summary);
        assertTrue(summary.contains(" tsClosedBegin=2 "), "VERIFY prints tsClosedBegin: " + summary);
        assertTrue(summary.contains(" tsClosedClose=5 "), "VERIFY prints tsClosedClose: " + summary);
        assertTrue(summary.contains(" tsClosedByName=cull:3,hiz:1 "),
                "VERIFY prints the by-name close counts: " + summary);
        assertTrue(summary.contains(" cullClosedAttempts=4 "),
                "VERIFY prints cullClosedAttempts: " + summary);
        assertTrue(summary.contains(" hizClosedAttempts=6 "),
                "VERIFY prints hizClosedAttempts: " + summary);
        assertTrue(summary.contains(" timestampClosedAttempts=7 "),
                "VERIFY prints timestampClosedAttempts: " + summary);
        assertTrue(summary.contains(" tsClosedLast=42:0:S1_cull_lightgrid:"),
                "VERIFY prints the last attempt's frame:slot:site:epoch tuple: " + summary);
        assertTrue(summary.contains(" tsClosedLastCmdRecording=false "),
                "VERIFY prints the canonical recording state at the last attempt: " + summary);
    }

    @Test
    @DisplayName("R-111: the writer pair's guard reads commandState.recording(), not frameBufferOpen")
    void guardReadsCanonicalState() {
        Harness h = newHarness();

        h.frame.commandState = null;
        h.frame.frameBufferOpen = true;
        assertFalse(h.funnel.facet$frameBufferRecording(),
                "null commandState is never recording even when frameBufferOpen is true");

        h.frame.commandState = new VulkanCommandBufferState(0L);
        h.frame.frameBufferOpen = true;
        assertFalse(h.funnel.facet$frameBufferRecording(),
                "INITIAL commandState is not recording even when frameBufferOpen is true");

        h.frame.commandState.begin();
        h.frame.frameBufferOpen = false;
        assertTrue(h.funnel.facet$frameBufferRecording(),
                "RECORDING commandState returns true regardless of frameBufferOpen");

        h.frame.commandState.end();
        h.frame.frameBufferOpen = true;
        assertFalse(h.funnel.facet$frameBufferRecording(),
                "EXECUTABLE (ended) commandState returns false even when frameBufferOpen is true");
    }

    @Test
    @DisplayName("R-120: the pack writer pair guards in the same form - no write, no registration, no slot advance when not recording")
    void packPairGuardForm() {
        Harness h = newHarness();
        h.frame.timestampPool = 1L;
        h.frame.timestampsUsable = true;
        h.frame.commandBuffer = null;
        h.frame.commandState = new VulkanCommandBufferState(0L); // not recording

        int slot = h.funnel.facet$beginPackPassTimestamp();
        assertEquals(-1, slot, "pack begin returns -1 when not recording");
        assertEquals(1L, h.funnel.tsClosedBeginAttempts, "pack begin increments tsClosedBeginAttempts");
        assertEquals(0, h.funnel.timestampSlots, "pack begin consumes no slot");
        assertEquals("pack-begin", h.funnel.tsClosedLastSite, "pack begin records site pack-begin");

        // Negative slot is a no-op on close.
        h.funnel.facet$closePackPassTimestamp(-1, true);
        assertEquals(0L, h.funnel.tsClosedCloseAttempts, "negative slot close is a no-op");

        h.funnel.facet$closePackPassTimestamp(0, true);
        assertEquals(1L, h.funnel.tsClosedCloseAttempts, "shadow pack close increments tsClosedCloseAttempts");
        assertEquals("pack-shadow", h.funnel.tsClosedLastSite, "shadow pack close records pack-shadow");

        h.funnel.facet$closePackPassTimestamp(0, false);
        assertEquals(2L, h.funnel.tsClosedCloseAttempts, "gbuffers pack close increments tsClosedCloseAttempts");
        assertEquals("pack-gbuffers", h.funnel.tsClosedLastSite, "gbuffers pack close records pack-gbuffers");
        assertEquals(0, h.funnel.timestampSlots, "discarded pack pairs do not advance timestampSlots");
        assertTrue(h.frame.timestampPackPassNames.isEmpty(),
                "discarded pack pairs must not register in timestampPackPassNames");
    }

    @Test
    @DisplayName("R-111: the stalled finish path resets commandState and clears frameBufferOpen together")
    void stalledFinishResetsTrackerAndClearsFlagTogether() {
        Harness h = newHarness();
        h.frame.commandState.begin();
        h.frame.frameBufferOpen = true;
        h.frame.gpuStalled = true;

        h.frame.facet$finishFrameBuffer();

        assertFalse(h.frame.commandState.recording(),
                "stalled finish resets commandState out of recording");
        assertFalse(h.frame.frameBufferOpen,
                "stalled finish clears frameBufferOpen alongside the state reset");
    }

    // ---- Documented structural exceptions (docs/test-contracts.md) ----------

    /**
     * Structural exception per {@code docs/test-contracts.md}: the once-per-frame cull entry seat
     * sits inside {@code VulkanBackendAdapter}'s device-bound terrain dispatch method and cannot be
     * invoked without a live {@code VkDevice} and terrain draw state.
     */
    @Test
    @DisplayName("R-111 (structural exception): the cull entry seat guards on commandState.recording() ahead of recordCullDispatch")
    void cullEntrySeatGuardsAheadOfDispatch() throws IOException {
        String adapter = read(ADAPTER);
        int guard = adapter.indexOf("this.lane1CullDispatchedFrame != this.frameCoordinator.frameId");
        assertTrue(guard >= 0, "the once-per-frame cull seat exists");
        String cullSeat = adapter.substring(guard, Math.min(adapter.length(), guard + 2600));
        int cullCheck = cullSeat.indexOf("if (!this.frameCoordinator.commandState.recording())");
        int cullCount = cullSeat.indexOf("this.funnel.cullClosedAttempts++;");
        int cullCall = cullSeat.indexOf("frontend.recordCullDispatch(");
        assertTrue(cullCheck >= 0, "the cull entry reads the coordinator's canonical recording state");
        assertTrue(cullCount > cullCheck && cullCall > cullCount,
                "the cull entry counts the attempt inside the guard, ahead of the record body");
    }

    /**
     * Structural exception per {@code docs/test-contracts.md}: {@code gpuMark} and
     * {@code recordFrameEndTimestamp} both early-return when {@code GpuPassTimingReport.enabled()}
     * is {@code false} (a {@code private static final boolean} read from JVM properties at class
     * load), so their recording-state guards are unreachable in the default test JVM.
     */
    @Test
    @DisplayName("R-101 (structural exception): the frame timestamp writers guard on the recording state ahead of their writes")
    void timestampWritersCountClosedAttempts() throws IOException {
        String coordinator = read(COORDINATOR);

        String mark = methodBody(coordinator, "void gpuMark(String label)");
        int markCheck = mark.indexOf("if (!this.commandState.recording())");
        int markCount = mark.indexOf("this.funnel.timestampClosedAttempts++;");
        int markNote = mark.indexOf("facet$noteClosedRecordAttempt(\"gpuMark\")");
        int markWrite = mark.indexOf("vkCmdWriteTimestamp(");
        assertTrue(markCheck >= 0, "gpuMark reads the canonical recording state");
        assertTrue(markCount > markCheck && markNote > markCheck && markWrite > markCount,
                "gpuMark counts and files the attempt inside the guard, ahead of its write");

        String end = methodBody(coordinator, "void recordFrameEndTimestamp()");
        int endCheck = end.indexOf("if (!this.commandState.recording())");
        int endCount = end.indexOf("this.funnel.timestampClosedAttempts++;");
        int endNote = end.indexOf("facet$noteClosedRecordAttempt(\"frameEnd\")");
        int endFlag = end.indexOf("this.frameEndTimestampWritten = true;");
        int endWrite = end.indexOf("vkCmdWriteTimestamp(");
        assertTrue(endCheck >= 0, "the frame-end writer reads the canonical recording state");
        assertTrue(endCount > endCheck && endNote > endCheck && endFlag > endCount && endWrite > endCount,
                "the frame-end writer counts and files the attempt inside the guard, ahead of the"
                        + " one-write flag and the direct write");
    }

    /**
     * Structural exception per {@code docs/test-contracts.md}: the live branch of
     * {@code facet$finishFrameBuffer()} calls native {@code vkEndCommandBuffer} on a live
     * {@code VkCommandBuffer}, so the relative ordering of HiZ recording, {@code commandState.end()},
     * and clearing {@code frameBufferOpen} is pinned structurally here (the stalled branch is
     * executed directly in {@link #stalledFinishResetsTrackerAndClearsFlagTogether()}).
     */
    @Test
    @DisplayName("R-111 (structural exception): the live finish path clears frameBufferOpen after HiZ and commandState.end()")
    void liveFinishClearsTheFlagWhereTheRecordingEnds() throws IOException {
        String body = methodBody(read(COORDINATOR), "void facet$finishFrameBuffer()");
        int stall = body.indexOf("if (this.gpuStalled)");
        assertTrue(stall >= 0, "the stalled early return exists");
        int firstClear = body.indexOf("this.frameBufferOpen = (false);");
        assertTrue(firstClear > stall,
                "no flag clear stands at the method head: the first clear is the stalled path's own");
        int hiz = body.indexOf("this.facet$recordHiZBuild();");
        int end = body.indexOf("this.commandState.end();");
        int liveClear = body.indexOf("this.frameBufferOpen = (false);", hiz);
        assertTrue(hiz >= 0 && end > hiz && liveClear > end,
                "the live path clears the flag after the recording ends, as submitCommands does:"
                        + " the HiZ build records while the flag is open");
    }

    /** Test working directories differ between the module gate and a repo-root run; both shapes are tried. */
    private static Path findRepoFile(String repoRelative) {
        Path direct = Paths.get(repoRelative);
        if (Files.exists(direct)) {
            return direct;
        }
        Path fromModule = Paths.get("..").resolve(repoRelative);
        if (Files.exists(fromModule)) {
            return fromModule;
        }
        throw new IllegalStateException("cannot locate " + repoRelative + " from " + Paths.get("").toAbsolutePath());
    }
}
