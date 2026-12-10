package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.soutalab.facet.vulkan.hal.FrameLinearRingAccess;
import org.soutalab.facet.vulkan.lane2.VanillaLane2FastPath;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The vanilla fast path's firing counters on the FACET_FRAME_STATS line, pinned by source
 * reading in the house style (see {@link FrameStatsRoutingWiringTest}): the report only
 * builds on a live frame boundary a device-less test cannot drive, so the wiring is what
 * a test can hold.
 * <p>
 * The counters themselves ({@code VanillaLane2FastPath.appended()} / {@code refused()})
 * existed since H1 landed and are behaviourally pinned in the fast path's own test, but
 * no readout named them: the q-0960 and q-0972 legs could not read whether the fast path
 * had fired at all and had to infer it from frame-time movement, which split by readout.
 * The promotion (q-facet-v040-0981) is read-only: the recorder lends the totals out and
 * the report prints the per-window deltas under the {@code fastPathAppended} /
 * {@code fastPathRefused} keys.
 */
class FastPathFrameStatsWiringTest {

    private static final String RECORDER =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java";
    private static final String REPORT =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/FrameStatsReport.java";

    /**
     * Structural exception: the accessor behaviour is executed above (the lent totals verifiably
     * move with the fast path's own counters); what remains a shape pin is that the wiring has
     * no shadow copy - a parallel counter could satisfy the behavioural test while diverging in
     * production.
     */
    @Test
    @DisplayName("the recorder lends the fast path's totals out under the report's names")
    void recorderExposesFastPathTotals() throws IOException {
        String recorder = read(RECORDER);
        assertTrue(recorder.contains("long vanillaFastPathAppended()"),
                "the recorder exposes the appended total for the frame-stats report");
        assertTrue(recorder.contains("return this.vanillaFastPath.appended();"),
                "the appended accessor reads the fast path's own counter, not a shadow copy");
        assertTrue(recorder.contains("long vanillaFastPathRefused()"),
                "the recorder exposes the refused total for the frame-stats report");
        assertTrue(recorder.contains("return this.vanillaFastPath.refused();"),
                "the refused accessor reads the fast path's own counter, not a shadow copy");
    }

    /**
     * Structural exception: the per-window delta behaviour is executed end to end above; this
     * pin keeps the composition shape the behavioural test cannot prove - that the subtraction
     * reads the recorder's totals rather than a parallel counter.
     */
    @Test
    @DisplayName("the report prints per-window deltas under fastPathAppended and fastPathRefused")
    void reportPrintsFastPathDeltas() throws IOException {
        String report = read(REPORT);
        assertTrue(report.contains("funnel.vanillaFastPathAppended() - this.lastFastPathAppended"),
                "fastPathAppended is the delta over the frames the report covers");
        assertTrue(report.contains("funnel.vanillaFastPathRefused() - this.lastFastPathRefused"),
                "fastPathRefused is the delta over the frames the report covers");
        assertTrue(report.contains("\" fastPathAppended=\" + fastPathAppendedDelta"),
                "the FACET_FRAME_STATS line carries the fastPathAppended key");
        assertTrue(report.contains("\" fastPathRefused=\" + fastPathRefusedDelta"),
                "the FACET_FRAME_STATS line carries the fastPathRefused key");
    }

    // ---- Execution tests ---------------------------------------------------------

    // The counters and the readout are CPU logic - the fast path's append arithmetic runs
    // against a fake ring (the seam FrameLinearRingAccess's own javadoc names for plain unit
    // tests) - so the chain is executed end to end on the full harness: appends and refusals
    // land in the totals the recorder lends out, and a real FACET_FRAME_STATS window prints
    // their per-window deltas. The delta composition shape stays pinned below.

    @Test
    @DisplayName("appends and refusals land in the totals the recorder lends out")
    void theCountersMoveThroughTheRealAppendPath() throws ReflectiveOperationException {
        Lane2ImmediateRecorder funnel = harness();
        VanillaLane2FastPath fastPath = fastPathOf(funnel);
        java.nio.ByteBuffer sourceBuffer = MemoryUtil.memAlloc(64);
        java.nio.ByteBuffer ringBuffer = MemoryUtil.memAlloc(4096);
        long source = MemoryUtil.memAddress(sourceBuffer);
        long ringMemory = MemoryUtil.memAddress(ringBuffer);
        try {
            FrameLinearRingAccess ring = fakeRing(ringMemory);

            // Bad inputs refuse before any arithmetic: no ring, no source, no vertices.
            assertFalse(fastPath.append(null, 0, 1L, source, 4, 16, 1, 7), "a null ring refuses");
            assertFalse(fastPath.append(ring, 0, 1L, 0L, 4, 16, 1, 7), "a null source refuses");
            assertFalse(fastPath.append(ring, 0, 1L, source, 0, 16, 1, 7), "no vertices refuses");
            assertEquals(0L, funnel.vanillaFastPathAppended(), "nothing appended through refusals");
            assertEquals(3L, funnel.vanillaFastPathRefused(),
                    "the recorder's lent-out refused total reads the fast path's own counter");

            assertTrue(fastPath.append(ring, 0, 1L, source, 4, 16, 1, 7),
                    "a well-formed append lands");
            assertEquals(1L, funnel.vanillaFastPathAppended(),
                    "the recorder's lent-out appended total reads the fast path's own counter");

            // Arithmetic overflow: a byte count that cannot fit the ring's offset range refuses.
            assertFalse(fastPath.append(ring, 0, 1L, source, Integer.MAX_VALUE / 2, 16, 1, 7),
                    "an overflowing byte count refuses");
            assertEquals(4L, funnel.vanillaFastPathRefused());
        } finally {
            MemoryUtil.memFree(sourceBuffer);
            MemoryUtil.memFree(ringBuffer);
        }
    }

    private static VanillaLane2FastPath fastPathOf(Lane2ImmediateRecorder funnel)
            throws ReflectiveOperationException {
        Field field = Lane2ImmediateRecorder.class.getDeclaredField("vanillaFastPath");
        field.setAccessible(true);
        return (VanillaLane2FastPath) field.get(funnel);
    }

    @Test
    @DisplayName("the report prints per-window fast-path deltas on FACET_FRAME_STATS")
    void theReportPrintsLiveFastPathDeltas() throws ReflectiveOperationException {
        Harness h = fullHarness();
        VanillaLane2FastPath fastPath = fastPathOf(h.funnel);
        java.nio.ByteBuffer sourceBuffer = MemoryUtil.memAlloc(64);
        java.nio.ByteBuffer ringBuffer = MemoryUtil.memAlloc(4096);
        long source = MemoryUtil.memAddress(sourceBuffer);
        long ringMemory = MemoryUtil.memAddress(ringBuffer);
        FrameStatsReport report = new FrameStatsReport(h.frame, h.funnel);
        report.seatOwner = h.owner;
        java.io.PrintStream saved = System.out;
        java.io.ByteArrayOutputStream captured = new java.io.ByteArrayOutputStream();
        System.setOut(new java.io.PrintStream(captured));
        try {
            fastPath.append(fakeRing(ringMemory), 0, 1L, source, 4, 16, 1, 7);
            fastPath.append(null, 0, 1L, source, 4, 16, 1, 7);
            driveWindow(report);
            fastPath.append(fakeRing(ringMemory), 0, 1L, source, 4, 16, 1, 7);
            driveWindow(report);
        } finally {
            System.setOut(saved);
            MemoryUtil.memFree(sourceBuffer);
            MemoryUtil.memFree(ringBuffer);
        }

        java.util.List<String> lines = captured.toString().lines()
                .filter(line -> line.contains("FACET_FRAME_STATS")).toList();
        assertEquals(2, lines.size(), "two report windows printed: " + captured);
        assertTrue(lines.get(0).contains("fastPathAppended=1"),
                "the first window prints its appended delta: " + lines.get(0));
        assertTrue(lines.get(0).contains("fastPathRefused=1"),
                "the first window prints its refused delta: " + lines.get(0));
        assertTrue(lines.get(1).contains("fastPathAppended=1"),
                "the second window reports its own append, not the cumulative total: " + lines.get(1));
        assertTrue(lines.get(1).contains("fastPathRefused=0"),
                "per-window, not cumulative: the first window's refusal is spent: " + lines.get(1));
    }

    /** A bump ring over real native memory - the fake the interface's javadoc prescribes. */
    private static FrameLinearRingAccess fakeRing(long base) {
        long[] cursor = {0L};
        return (FrameLinearRingAccess) Proxy.newProxyInstance(
                FastPathFrameStatsWiringTest.class.getClassLoader(),
                new Class<?>[] {FrameLinearRingAccess.class},
                (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "alloc":
                            long size = (Long) args[1];
                            long alignment = (Long) args[2];
                            long aligned = (cursor[0] + alignment - 1) / alignment * alignment;
                            if (aligned + size > 4096) {
                                return -1L;
                            }
                            cursor[0] = aligned + size;
                            return aligned;
                        case "mappedAddress":
                            return base + (Long) args[1];
                        default:
                            Class<?> type = method.getReturnType();
                            if (type == long.class) return 0L;
                            if (type == int.class) return 0;
                            if (type == boolean.class) return false;
                            return null;
                    }
                });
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

    /** Fills one report window: a baseline call plus enough interval calls to trigger the print. */
    private static void driveWindow(FrameStatsReport report) {
        report.facet$frameStatsReport("test");
        for (int i = 0; i < 130; i++) {
            report.facet$frameStatsReport("test");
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
