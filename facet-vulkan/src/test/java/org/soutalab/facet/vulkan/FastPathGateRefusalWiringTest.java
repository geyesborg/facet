package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.lwjgl.vulkan.VkCommandBuffer;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The vanilla fast path's per-gate refusal counters, pinned by source reading in the house
 * style (see {@link FastPathFrameStatsWiringTest}): the take test itself only runs against a
 * live frame a device-less test cannot drive, so the wiring is what a test can hold.
 * <p>
 * The q-facet-v040-0982 leg read {@code fastPathAppended=0} and {@code fastPathRefused=0}
 * over ~14k frames with the probe on: every offer died in the take test, but the test's gates
 * counted nothing (only {@code VanillaLane2FastPath.append()} counted its own refusals), so
 * the leg could not name the gate. The promotion counts each take-test refusal at its own
 * seat ({@code FP_GATE_*}), lends the totals out beside the appended/refused totals, and the
 * report prints the per-window deltas under {@code fastPathGateRefusals} - the readout the
 * next leg uses to name the interference seat before any gate is redesigned.
 */
class FastPathGateRefusalWiringTest {

    private static final String RECORDER =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java";
    private static final String REPORT =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/FrameStatsReport.java";

    /**
     * Structural exception: the counting and reporting are executed above, but the seat
     * placement inside the take-test chain cannot be driven - VanillaLane2FastPath.ENABLED is a
     * class-load-time probe read, and enabling it for the suite would change production behaviour
     * in every other test sharing the JVM. The seats remain source pins.
     */
    @Test
    @DisplayName("every take-test refusal seat counts its own refusal")
    void takeTestCountsEachGate() throws IOException {
        String recorder = read(RECORDER);
        String[] seats = {
                "FP_GATE_REPLAYING", "FP_GATE_FONT_PENDING", "FP_GATE_TARGET_NOT_MAIN",
                "FP_GATE_GPU_STALLED", "FP_GATE_CAPTURE_ACTIVE", "FP_GATE_SHADOW_SWEEP",
                "FP_GATE_FORMAT_OR_MODE", "FP_GATE_RING_UNAVAILABLE", "FP_GATE_TEXTURE_REGISTRY",
                "FP_GATE_TEXTURE_MIRROR", "FP_GATE_PREPARE_REFUSED", "FP_GATE_COLOR_MIRROR",
                "FP_GATE_APPEND_REFUSED"};
        for (String seat : seats) {
            assertTrue(recorder.contains("facet$noteFastPathGateRefusal(" + seat + ")"),
                    "the take test counts a refusal at seat " + seat);
        }
        assertTrue(recorder.contains("long[] vanillaFastPathGateRefusals()"),
                "the recorder lends the per-gate totals out for the frame-stats report");
        assertTrue(recorder.contains("return this.fastPathGateRefusals.clone();"),
                "the gate accessor hands out a snapshot, not the live array");
    }

    /**
     * Structural exception: the delta composition is executed end to end above; this pin keeps
     * only the seat-placement shape the behavioural test cannot prove - that the report reads the
     * recorder's own snapshot rather than a parallel counter.
     */
    @Test
    @DisplayName("the report prints per-window gate deltas under fastPathGateRefusals")
    void reportPrintsGateDeltas() throws IOException {
        String report = read(REPORT);
        assertTrue(report.contains("funnel.vanillaFastPathGateRefusals()"),
                "the report reads the per-gate totals from the recorder");
        assertTrue(report.contains("Lane2ImmediateRecorder.FAST_PATH_GATE_NAMES[gate]"),
                "the report names each seat from the recorder's own name table");
        assertTrue(report.contains("\" fastPathGateRefusals=\" + fastPathGateRefusalsDelta"),
                "the FACET_FRAME_STATS line carries the fastPathGateRefusals key");
    }

    // ---- Execution tests ---------------------------------------------------------

    // The counting half of the wiring is CPU logic - a refusal increments one slot of the
    // recorder's per-gate array, the accessor hands out a snapshot, and the report composes
    // per-window deltas from successive snapshots - so it is executed here on the full harness.
    // (The take-test chain itself stays unreachable in tests: VanillaLane2FastPath.ENABLED is a
    // class-load-time probe read, so the gates' seat placement remains pinned by source below.)

    @Test
    @DisplayName("each refusal lands in its own gate slot and the accessor snapshots")
    void refusalsLandInTheirOwnSlots() throws ReflectiveOperationException {
        Lane2ImmediateRecorder funnel = harness();
        Method note = Lane2ImmediateRecorder.class.getDeclaredMethod(
                "facet$noteFastPathGateRefusal", int.class);
        note.setAccessible(true);

        note.invoke(funnel, Lane2ImmediateRecorder.FP_GATE_TARGET_NOT_MAIN);
        note.invoke(funnel, Lane2ImmediateRecorder.FP_GATE_TARGET_NOT_MAIN);
        note.invoke(funnel, Lane2ImmediateRecorder.FP_GATE_TARGET_NOT_MAIN);
        note.invoke(funnel, Lane2ImmediateRecorder.FP_GATE_FONT_PENDING);

        long[] snapshot = funnel.vanillaFastPathGateRefusals();
        assertEquals(3L, snapshot[Lane2ImmediateRecorder.FP_GATE_TARGET_NOT_MAIN],
                "three target-not-main refusals counted at their own seat");
        assertEquals(1L, snapshot[Lane2ImmediateRecorder.FP_GATE_FONT_PENDING],
                "the font-pending refusal counted at its own seat");
        for (int gate = 0; gate < snapshot.length; gate++) {
            if (gate != Lane2ImmediateRecorder.FP_GATE_TARGET_NOT_MAIN
                    && gate != Lane2ImmediateRecorder.FP_GATE_FONT_PENDING) {
                assertEquals(0L, snapshot[gate],
                        "no other seat moved: " + Lane2ImmediateRecorder.FAST_PATH_GATE_NAMES[gate]);
            }
        }
        snapshot[Lane2ImmediateRecorder.FP_GATE_TARGET_NOT_MAIN] = 99L;
        assertNotSame(99L, funnel.vanillaFastPathGateRefusals()[Lane2ImmediateRecorder.FP_GATE_TARGET_NOT_MAIN],
                "the accessor hands out a snapshot, not the live array");
    }

    @Test
    @DisplayName("the report prints per-window gate deltas under fastPathGateRefusals")
    void theReportPrintsLivePerWindowDeltas() throws ReflectiveOperationException {
        Harness h = fullHarness();
        Method note = Lane2ImmediateRecorder.class.getDeclaredMethod(
                "facet$noteFastPathGateRefusal", int.class);
        note.setAccessible(true);
        FrameStatsReport report = new FrameStatsReport(h.frame, h.funnel);
        report.seatOwner = h.owner;

        note.invoke(h.funnel, Lane2ImmediateRecorder.FP_GATE_TARGET_NOT_MAIN);
        note.invoke(h.funnel, Lane2ImmediateRecorder.FP_GATE_TARGET_NOT_MAIN);
        note.invoke(h.funnel, Lane2ImmediateRecorder.FP_GATE_PREPARE_REFUSED);

        java.io.PrintStream saved = System.out;
        java.io.ByteArrayOutputStream captured = new java.io.ByteArrayOutputStream();
        System.setOut(new java.io.PrintStream(captured));
        try {
            driveWindow(report);
            note.invoke(h.funnel, Lane2ImmediateRecorder.FP_GATE_FONT_PENDING);
            driveWindow(report);
        } finally {
            System.setOut(saved);
        }

        String output = captured.toString();
        java.util.List<String> lines = output.lines()
                .filter(line -> line.contains("FACET_FRAME_STATS")).toList();
        assertEquals(2, lines.size(), "two report windows printed: " + output);
        String first = lines.get(0);
        assertTrue(first.contains("fastPathGateRefusals=["),
                "the report carries the fastPathGateRefusals key: " + first);
        assertTrue(first.contains("targetNotMain=2"),
                "the window's target-not-main delta prints by its seat name: " + first);
        assertTrue(first.contains("prepareRefused=1"),
                "the window's prepare refusal delta prints: " + first);
        assertTrue(!first.contains("fontPending"),
                "seats with no refusals stay out of the print: " + first);
        assertTrue(lines.get(1).contains("fontPending=1"),
                "the next window reports its own delta, not the cumulative total: " + lines.get(1));
        assertTrue(!lines.get(1).contains("targetNotMain"),
                "the first window's refusals do not leak into the second: " + lines.get(1));
    }

    /** Fills one report window: a baseline call plus enough interval calls to trigger the print. */
    private static void driveWindow(FrameStatsReport report) {
        report.facet$frameStatsReport("test");
        for (int i = 0; i < 130; i++) {
            report.facet$frameStatsReport("test");
        }
    }

    private record Harness(FrameCoordinator frame, Lane2ImmediateRecorder funnel, VulkanBackendAdapter owner) {
    }

    private static void setField(Object target, String name, Object value) throws ReflectiveOperationException {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private static Lane2ImmediateRecorder harness() {
        return fullHarness().funnel;
    }

    private static Harness fullHarness() {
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
            setField(owner, "copyReadSide", copyReadSide);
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
            return new Harness(frame, funnel, owner);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    // ---- Documented structural exceptions (docs/test-contracts.md) -------------------

    private static String read(String repoRelative) throws IOException {
        return Files.readString(findRepoFile(repoRelative)).replace("\r\n", "\n");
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
        return direct;
    }
}
