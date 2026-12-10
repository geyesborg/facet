package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contracts for the drawpath audit's reader wiring (X-1): the verification line carries a loss
 * aggregate a leg gate can fail on, the retired flush-boundary census has no output seat, the
 * log limiter's suppression counts are readable mid-run, zombie counters that could never move
 * are gone from both the statistics classes and the summary line, post-accept replacement drops
 * increment {@code postAcceptDroppedByFormat} per format, and unwired {@link FallbackPaths}
 * constants are not declared.
 * <p>
 * Executed directly against {@link BackendDiagnostics}, {@link Lane2ImmediateRecorder},
 * {@link TargetStatistics}, {@link ImmediateStatistics}, {@link SubmissionStatistics}, and
 * {@link FallbackPaths} (no source-string checks; {@code docs/test-contracts.md}).
 */
class LossAggregateReaderContractTest {

    private record Harness(
            BackendDiagnostics reports,
            FrameCoordinator frame,
            Lane2ImmediateRecorder funnel,
            PresentSwapchain present) {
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
            frame.commandBuffer = TestInstances.allocate(org.lwjgl.vulkan.VkCommandBuffer.class);
            frame.commandState = new VulkanCommandBufferState(0L);
            funnel.presentSwapchain = present;
            funnel.owner = owner;
            present.seatOwner = owner;
            reports.bind(frame, funnel, present, owner);
            return new Harness(reports, frame, funnel, present);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static int count(String text, String needle) {
        int found = 0;
        int from = 0;
        while ((from = text.indexOf(needle, from)) >= 0) {
            found++;
            from += needle.length();
        }
        return found;
    }

    private static Set<String> memberNames(Class<?> type) {
        return Stream.concat(
                Stream.of(type.getDeclaredFields()).map(Field::getName),
                Stream.of(type.getDeclaredMethods()).map(Method::getName)
        ).collect(Collectors.toSet());
    }

    @Test
    void verificationSummaryCarriesTheLossAggregate() {
        Harness h = newHarness();

        String baseline = h.reports.verificationSummary();
        assertTrue(baseline.contains(
                        "lossAggregate=[postAcceptDroppedGroups=0,"
                                + "orderingFlushFailures=0,"
                                + "orderingFlushDroppedBatches=0,"
                                + "stalledGeometryDrops=0,"
                                + "stalledGeometryDroppedBatches=0,"
                                + "unflushedTargetGroupsDropped=0,"
                                + "windowFlushFailures=0,"
                                + "staleGroupRefusals=0,"
                                + "total=0]"),
                "baseline verification summary carries the all-zero loss aggregate");

        // Bump each of the 8 members to a distinct value (1..8, sum = 36) to verify both
        // individual formatting and the summed total.
        h.funnel.immediateStatistics.addPostAcceptDroppedGroups(1);
        for (int i = 0; i < 2; i++) h.funnel.immediateStatistics.noteOrderingFlushFailures();
        h.funnel.immediateStatistics.addOrderingFlushDroppedBatches(3L);
        for (int i = 0; i < 4; i++) h.frame.submissionStatistics.noteStalledGeometryDrops();
        for (int i = 0; i < 5; i++) h.frame.submissionStatistics.noteStalledGeometryDroppedBatches();
        for (int i = 0; i < 6; i++) h.funnel.targetStatistics.noteUnflushedTargetGroupsDropped();
        for (int i = 0; i < 7; i++) h.funnel.targetStatistics.noteWindowFlushFailures();
        for (int i = 0; i < 8; i++) h.funnel.immediateStatistics.noteStaleGroupRefusals();

        String populated = h.reports.verificationSummary();
        assertTrue(populated.contains(
                        "lossAggregate=[postAcceptDroppedGroups=1,"
                                + "orderingFlushFailures=2,"
                                + "orderingFlushDroppedBatches=3,"
                                + "stalledGeometryDrops=4,"
                                + "stalledGeometryDroppedBatches=5,"
                                + "unflushedTargetGroupsDropped=6,"
                                + "windowFlushFailures=7,"
                                + "staleGroupRefusals=8,"
                                + "total=36]"),
                "verification summary reports each loss counter and their summed total");
    }

    @Test
    void flushBoundaryCensusIsGoneFromTheSummary() {
        Harness h = newHarness();
        String summary = h.reports.verificationSummary();
        assertFalse(summary.contains("flushBoundary=["),
                "the retired census bracket is not printed in the verification summary");

        Set<String> members = memberNames(BackendDiagnostics.class);
        assertFalse(members.contains("flushBoundarySummary"),
                "the retired flushBoundarySummary method has no seat left in BackendDiagnostics");
        for (Field field : BackendDiagnostics.class.getDeclaredFields()) {
            assertFalse(field.getType().getSimpleName().contains("FlushBoundaryCensus"),
                    "BackendDiagnostics must not hold a retired FlushBoundaryCensus field");
        }
    }

    @Test
    void logLimiterSuppressionIsReadableFromTheSummary() {
        Harness h = newHarness();
        String summary = h.reports.verificationSummary();
        String expected = FacetLogLimiter.suppressionSummary();
        assertFalse(expected.isEmpty(), "FacetLogLimiter.suppressionSummary produces a non-empty token");
        assertTrue(summary.contains(expected),
                "the verification summary must splice FacetLogLimiter.suppressionSummary()");
    }

    @Test
    void zombieCountersAreNotPrinted() {
        Harness h = newHarness();
        String summary = h.reports.verificationSummary();
        for (String key : new String[] {"drawsWithoutCommandBuffer=", "immediateDeferredNextFrame=",
                "unflushedTargetPassFailures=", "lastUnflushedTargetFailure=",
                "windowFlushDroppedBatches=", "compositePresentRefusals=",
                "outsideWorldPassRefusals="}) {
            assertFalse(summary.contains(key), "zombie key still printed: " + key);
        }
        // Key collision guard: offTargetRefusals= must be printed once (by the live reason map),
        // not duplicated by a zero counter that overwrites it for last-wins readers.
        assertEquals(1, count(summary, " offTargetRefusals="),
                "offTargetRefusals must be printed exactly once, by the live reason map");
    }

    @Test
    void zombieCountersAreRemovedFromTheStatistics() {
        Set<String> targetMembers = memberNames(TargetStatistics.class);
        for (String member : new String[] {"offTargetRefusals", "outsideWorldPassRefusals",
                "compositePresentRefusals", "unflushedTargetPassFailures", "windowFlushDroppedBatches"}) {
            assertFalse(targetMembers.contains(member),
                    "zombie member still in TargetStatistics: " + member);
        }

        Set<String> immediateMembers = memberNames(ImmediateStatistics.class);
        for (String member : new String[] {"drawsWithoutCommandBuffer", "immediateDeferredNextFrame"}) {
            assertFalse(immediateMembers.contains(member),
                    "zombie member still in ImmediateStatistics: " + member);
        }

        Set<String> recorderMembers = memberNames(Lane2ImmediateRecorder.class);
        assertFalse(recorderMembers.contains("lastUnflushedTargetFailure"),
                "the never-written lastUnflushedTargetFailure member is removed");
    }

    @Test
    void droppedByFormatIsWiredAtThePostAcceptDropSite() throws Exception {
        Harness h = newHarness();
        assertEquals(VulkanImmediateFormats.COUNT, h.funnel.postAcceptDroppedByFormat.length,
                "postAcceptDroppedByFormat is sized from VulkanImmediateFormats.COUNT");
        assertEquals(h.funnel.drawnByFormat.length, h.funnel.postAcceptDroppedByFormat.length,
                "postAcceptDroppedByFormat matches drawnByFormat length");

        ImmediateGroup g1 = TestInstances.allocate(ImmediateGroup.class);
        g1.formatId = 1;
        g1.batches = 3;
        ImmediateGroup g2 = TestInstances.allocate(ImmediateGroup.class);
        g2.formatId = 6;
        g2.batches = 5;
        h.funnel.immediateGroups.add(g1);
        h.funnel.immediateGroups.add(g2);

        h.funnel.targetRegistry.noteReplacementAnnounced();
        h.funnel.flushPendingBeforeGlDraw();

        assertEquals(3, h.funnel.postAcceptDroppedByFormat[1],
                "replacement-boundary drop accumulates batches under formatId 1");
        assertEquals(5, h.funnel.postAcceptDroppedByFormat[6],
                "replacement-boundary drop accumulates batches under formatId 6");
        assertEquals(8, h.funnel.immediateStatistics.postAcceptDroppedGroups(),
                "total post-accept dropped batches matches the per-format sum");
        assertTrue(h.funnel.immediateGroups.isEmpty(),
                "dropped groups are cleared from the queue");
    }

    @Test
    void unwiredFallbackPathNamesAreNotDeclared() throws Exception {
        Set<String> declared = Stream.of(FallbackPaths.class.getDeclaredFields())
                .map(Field::getName)
                .collect(Collectors.toSet());

        for (String removed : new String[] {"PRESENT_DIRECT", "SLAB_ALLOC", "GLSM_ASYNC"}) {
            assertFalse(declared.contains(removed),
                    "unwired path constant still declared: " + removed);
        }
        for (String wired : new String[] {"TERRAIN_ENGINE", "TERRAIN_UPLOAD", "SYNC_TIMELINE", "RING_ALLOC"}) {
            Field field = FallbackPaths.class.getDeclaredField(wired);
            int mods = field.getModifiers();
            assertTrue(Modifier.isPublic(mods) && Modifier.isStatic(mods) && Modifier.isFinal(mods),
                    "wired path constant must be public static final: " + wired);
            assertEquals(String.class, field.getType());
            String value = (String) field.get(null);
            assertFalse(value == null || value.isBlank(),
                    "wired path constant must hold a non-blank name: " + wired);
        }
    }
}
