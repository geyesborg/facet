package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.lwjgl.vulkan.VkCommandBuffer;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The drawpath audit's batch-counting bundle (L-B: DP-01 aggregation side, DP-09, DP-10,
 * DP-12, DP-15, DP-33, and the X-1 {@code offTargetRefusals} key collision).
 * <p>
 * Execution tests exercise the real production classes ({@link Lane2ImmediateRecorder},
 * {@link BackendDiagnostics}, {@link TargetStatistics}, {@link ImmediateStatistics},
 * {@link RenderTargetRegistry}, {@link ImmediateGroup}):
 * <ul>
 *   <li>DP-12: {@code facet$drawParticleGroupFallback}, {@code facet$drawGroupDirect}, and
 *   {@code facet$emitNonQuadGroup} return {@code false} and increment {@code batchDroppedDraws}
 *   when a group is dropped instead of drawn.</li>
 *   <li>DP-12 / DP-01: {@code batchDroppedDraws}, {@code batchDiscardedSegments}, and
 *   {@code offerRefusals} are package-private on {@link Lane2ImmediateRecorder} and print their
 *   live values in {@link BackendDiagnostics#verificationSummary()}.</li>
 *   <li>DP-09 / X-1: zombie fields/accessors are absent from {@link TargetStatistics} and
 *   {@link Lane2ImmediateRecorder}, zombie keys are absent from {@code verificationSummary()},
 *   {@code offTargetRefusals=} prints exactly once with the live by-reason map, and
 *   {@code windowFlushFailures} / {@code unflushedTargetGroupsDropped} print live increments.</li>
 *   <li>DP-10: {@code postAcceptDroppedByFormat} is sized to {@link VulkanImmediateFormats#COUNT},
 *   {@code flushPendingBeforeGlDraw()} under {@link RenderTargetRegistry#noteReplacementAnnounced()}
 *   populates both per-format and scalar counts, and {@code verificationSummary()} prints
 *   {@code totalPostAcceptDrops=} with the live sum.</li>
 *   <li>DP-33: {@code offTargetRedirects} prints its live value in {@code verificationSummary()}.</li>
 * </ul>
 * Two minimal structural exceptions remain per {@code docs/test-contracts.md} for device-bound
 * seats that CPU tests cannot drive:
 * <ol>
 *   <li>{@code drawPendingImmediate}'s {@code groupDrew} gate around drawn/recorded/sky accounting
 *   (binds pipelines and descriptors on a live frame command buffer).</li>
 *   <li>The routing-failure {@code catch} block in {@code Lane2ImmediateRecorder} that increments
 *   {@code offTargetRedirects} beside {@code lastOffTargetFailure} (requires a live target-routing
 *   Vulkan error).</li>
 * </ol>
 */
class DrawpathBatchCountingWiringTest {

    private static final String ROOT = "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/";
    private static final String BACKEND = ROOT + "Lane2ImmediateRecorder.java";

    private record Harness(
            BackendDiagnostics reports,
            FrameCoordinator frame,
            Lane2ImmediateRecorder funnel) {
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
            return new Harness(reports, frame, funnel);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String read(String repoRelative) throws IOException {
        return Files.readString(findRepoFile(repoRelative)).replace("\r\n", "\n");
    }

    private static int occurrences(String source, String needle) {
        int count = 0;
        for (int at = source.indexOf(needle); at >= 0; at = source.indexOf(needle, at + 1)) {
            count++;
        }
        return count;
    }

    private static boolean hasMemberNamed(Class<?> type, String name) {
        for (Field f : type.getDeclaredFields()) {
            if (f.getName().equals(name)) {
                return true;
            }
        }
        for (Method m : type.getDeclaredMethods()) {
            if (m.getName().equals(name)) {
                return true;
            }
        }
        return false;
    }

    // ---- Execution tests ----------------------------------------------------

    @Test
    @DisplayName("DP-12: the twin fallbacks and non-quad emitter return false and count batchDroppedDraws on a drop")
    void fallbacksReturnFalseOnDrop() throws ReflectiveOperationException {
        Harness h = newHarness();
        ImmediateGroup group = TestInstances.allocate(ImmediateGroup.class);
        ByteBuffer push = ByteBuffer.allocate(64);

        // Particle fallback with no drawRecords / null mesh drops and returns false.
        PreparedImmediate particlePrepared = TestInstances.allocate(PreparedImmediate.class);
        setField(particlePrepared, "pipeline", TestInstances.allocate(VulkanImmediateParticleRecordsPipeline.class));
        assertFalse(h.funnel.facet$drawParticleGroupFallback(group, null, particlePrepared, push),
                "particle fallback must return false when a group is dropped");
        assertEquals(1L, h.funnel.batchDroppedDraws,
                "particle fallback drop must increment batchDroppedDraws");

        // Direct fallback with null pipeline / null mesh drops and returns false.
        PreparedImmediate emptyPrepared = TestInstances.allocate(PreparedImmediate.class);
        assertFalse(h.funnel.facet$drawGroupDirect(group, null, emptyPrepared, push),
                "direct fallback must return false when a group is dropped");
        assertEquals(2L, h.funnel.batchDroppedDraws,
                "direct fallback drop must increment batchDroppedDraws");

        // Non-quad emitter with null pipeline / null mesh delegates to direct fallback, drops, and returns false.
        assertFalse(h.funnel.facet$emitNonQuadGroup(group, null, emptyPrepared, push),
                "non-quad emitter must return false when a group is dropped");
        assertEquals(3L, h.funnel.batchDroppedDraws,
                "non-quad emitter drop must increment batchDroppedDraws");
    }

    @Test
    @DisplayName("DP-12/DP-01: the loss counters and the refusal total print live values on FACET_VERIFY")
    void verifyPromotions() {
        Harness h = newHarness();
        h.funnel.batchDroppedDraws = 11L;
        h.funnel.batchDiscardedSegments = 13L;
        h.funnel.offerRefusals = 17L;

        String summary = h.reports.verificationSummary();

        assertTrue(summary.contains(" batchDroppedDraws=11 "),
                "VERIFY prints live batchDroppedDraws: " + summary);
        assertTrue(summary.contains(" batchDiscardedSegments=13 "),
                "VERIFY prints live batchDiscardedSegments: " + summary);
        assertTrue(summary.contains(" offerRefusals=17 "),
                "VERIFY prints live offerRefusals: " + summary);
    }

    @Test
    @DisplayName("DP-09/X-1: the zombie counters and the duplicate offTargetRefusals print are gone")
    void zombiesRemoved() {
        assertFalse(hasMemberNamed(TargetStatistics.class, "windowFlushDroppedBatches"),
                "windowFlushDroppedBatches is removed from TargetStatistics");
        assertFalse(hasMemberNamed(TargetStatistics.class, "unflushedTargetPassFailures"),
                "unflushedTargetPassFailures is removed from TargetStatistics");
        assertFalse(hasMemberNamed(TargetStatistics.class, "offTargetRefusals"),
                "never-incremented offTargetRefusals is removed from TargetStatistics");
        assertFalse(hasMemberNamed(Lane2ImmediateRecorder.class, "lastUnflushedTargetFailure"),
                "lastUnflushedTargetFailure is removed from Lane2ImmediateRecorder");

        Harness h = newHarness();
        h.funnel.offTargetRefusalsByReason.put("missing-target", 4);
        for (int i = 0; i < 3; i++) {
            h.funnel.targetStatistics.noteWindowFlushFailures();
        }
        for (int i = 0; i < 5; i++) {
            h.funnel.targetStatistics.noteUnflushedTargetGroupsDropped();
        }

        String summary = h.reports.verificationSummary();

        assertFalse(summary.contains("windowFlushDroppedBatches="),
                "VERIFY no longer prints windowFlushDroppedBatches: " + summary);
        assertFalse(summary.contains("unflushedTargetPassFailures="),
                "VERIFY no longer prints unflushedTargetPassFailures: " + summary);
        assertFalse(summary.contains("lastUnflushedTargetFailure"),
                "VERIFY no longer prints lastUnflushedTargetFailure: " + summary);
        assertEquals(1, occurrences(summary, "offTargetRefusals="),
                "offTargetRefusals= prints exactly once (no X-1 key collision): " + summary);
        assertTrue(summary.contains("offTargetRefusals={missing-target=4}"),
                "the surviving offTargetRefusals print is the live by-reason map: " + summary);
        assertTrue(summary.contains(" windowFlushFailures=3 "),
                "the live windowFlushFailures counter prints: " + summary);
        assertTrue(summary.contains(" unflushedTargetGroupsDropped=5 "),
                "the live unflushedTargetGroupsDropped counter prints: " + summary);
    }

    @Test
    @DisplayName("DP-10: postAcceptDroppedByFormat is sized from COUNT, records replacement drops, and prints totalPostAcceptDrops")
    void postAcceptDropsWiredAndAggregated() throws ReflectiveOperationException {
        Harness h = newHarness();
        assertEquals(VulkanImmediateFormats.COUNT, h.funnel.postAcceptDroppedByFormat.length,
                "postAcceptDroppedByFormat is sized from VulkanImmediateFormats.COUNT");

        ImmediateGroup g1 = TestInstances.allocate(ImmediateGroup.class);
        g1.formatId = 1;
        g1.batches = 4;
        ImmediateGroup g2 = TestInstances.allocate(ImmediateGroup.class);
        g2.formatId = 6;
        g2.batches = 9;
        h.funnel.immediateGroups.add(g1);
        h.funnel.immediateGroups.add(g2);

        h.funnel.targetRegistry.noteReplacementAnnounced();
        h.funnel.flushPendingBeforeGlDraw();

        assertEquals(4, h.funnel.postAcceptDroppedByFormat[1],
                "format 1 records its dropped batch count");
        assertEquals(9, h.funnel.postAcceptDroppedByFormat[6],
                "format 6 records its dropped batch count");
        assertEquals(13, h.funnel.immediateStatistics.postAcceptDroppedGroups(),
                "scalar post-accept dropped count matches the per-format sum");

        String summary = h.reports.verificationSummary();
        assertTrue(summary.contains(" totalPostAcceptDrops=13 "),
                "VERIFY prints the live totalPostAcceptDrops aggregate: " + summary);
    }

    @Test
    @DisplayName("DP-33: offTargetRedirects prints its live value on FACET_VERIFY")
    void offTargetRedirectPrintsOnVerify() {
        Harness h = newHarness();
        h.funnel.offTargetRedirects = 6L;

        String summary = h.reports.verificationSummary();

        assertTrue(summary.contains(" offTargetRedirects=6 "),
                "VERIFY prints live offTargetRedirects: " + summary);
    }

    // ---- Documented structural exceptions (docs/test-contracts.md) ----------

    /**
     * Structural exception per {@code docs/test-contracts.md}: {@code drawPendingImmediate}
     * binds pipelines and descriptor sets onto a live frame command buffer and cannot be driven
     * without a live {@code VkDevice}. The fallback drop-return contract is executed directly in
     * {@link #fallbacksReturnFalseOnDrop()}; this test pins the {@code groupDrew} accounting gate
     * inside {@code drawPendingImmediate}.
     */
    @Test
    @DisplayName("DP-12 (structural exception): the drain gates the drawn accounting and sky census on groupDrew")
    void drainGatesDrawnAccountingOnGroupDrew() throws IOException {
        String backend = read(BACKEND);
        int drain = backend.indexOf("void drawPendingImmediate(Long onlyTarget)");
        assertTrue(drain >= 0, "the drain exists");
        String body = backend.substring(drain, Math.min(backend.length(), drain + 120000));
        assertTrue(body.contains("boolean groupDrew = false;"),
                "the drain declares the drawn flag beside the capture flag");
        assertTrue(body.contains("groupDrew = batchCaptured || fallbackDrawn"),
                "the flag is computed from the three routes after the dispatch");
        assertTrue(body.contains("if (skyGroup && groupDrew) {"),
                "the sky census counts only groups that drew");
        int gate = body.indexOf("if (groupDrew) {");
        int recorded = body.indexOf("this.immediateStatistics.addImmediateRecordedBatches(batches);");
        int drawn = body.indexOf("this.immediateStatistics.noteImmediateGroupsDrawn();");
        int flushed = body.indexOf("this.immediateStatistics.noteImmediateGroupsFlushed();");
        assertTrue(gate >= 0 && recorded > gate && drawn > gate,
                "the recorded/drawn counters sit inside the gate");
        assertTrue(flushed > drawn,
                "the flushed counter remains, after the gate");
        String gateBody = body.substring(gate, flushed);
        assertTrue(gateBody.contains("this.drawnByFormat[group.formatId] += batches;"),
                "the per-format drawn row is gated too");
        assertFalse(gateBody.contains("noteImmediateGroupsFlushed"),
                "the flushed counter is not inside the gate: the group was flushed either way");
    }

    /**
     * Structural exception per {@code docs/test-contracts.md}: triggering a live off-target
     * routing failure requires a device-bound target switch failure. The VERIFY summary print is
     * executed directly in {@link #offTargetRedirectPrintsOnVerify()}; this test pins the single
     * increment seat beside {@code lastOffTargetFailure = describe(error)}.
     */
    @Test
    @DisplayName("DP-33 (structural exception): offTargetRedirects increments once beside lastOffTargetFailure")
    void offTargetRedirectCatchSeatWiring() throws IOException {
        String backend = read(BACKEND);
        assertEquals(1, occurrences(backend, "this.offTargetRedirects++;"),
                "the redirect counter has exactly one increment site");
        int failure = backend.indexOf("this.lastOffTargetFailure = describe(error);");
        int increment = backend.indexOf("this.offTargetRedirects++;");
        assertTrue(failure >= 0 && increment > failure && increment - failure < 200,
                "the increment sits in the routing-failure catch, beside the failure text");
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
