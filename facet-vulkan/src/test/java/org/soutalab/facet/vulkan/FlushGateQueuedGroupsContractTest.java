package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;
import org.lwjgl.vulkan.VkCommandBuffer;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The pre-draw flush gate keeps queued groups reachable when nothing is open
 * (rewrite-regression audit pre-0.2 item A7, from the 0.2.1..0.2.2-rc1 fix
 * {@code 1ded9bf10}).
 *
 * <p>The original failure: a flush that ran while no group was open returned
 * without flushing the groups already closed and queued, so those groups were
 * never drawn. The descendant seat is {@code Lane2ImmediateRecorder}'s
 * {@code flushPendingBeforeGlDraw}: its early return is the conjunction
 * "no open work <em>and</em> an empty queue", where "open work" is the open
 * mesh, the geometry lease and the font batch only - the queue is deliberately
 * not part of it, so a non-empty queue alone carries the call past the gate
 * into the group flush. The regression form is the bare
 * {@code if (!hasOpenWork) return;} (or the queue folded into the open-work
 * test), which re-seals the queued groups behind "nothing is open".
 *
 * <p>The recorder needs a live recording context, so the gate is pinned in the
 * source shape this codebase uses for recorder seats (the evicted-descriptor
 * rebuild pin is the same form).
 */
class FlushGateQueuedGroupsContractTest {

    @Test
    void theEarlyReturnNeedsAnEmptyQueueAsWellAsNoOpenWork() throws IOException {
        String gate = flushGate(source());
        assertTrue(gate.contains("if (!hasOpenWork && this.immediateGroups.isEmpty()) {"),
                "the flush returns early only when nothing is open AND nothing is queued");
        assertFalse(gate.contains("if (!hasOpenWork) return"),
                "A7's regression form: the bare open-work test seals queued groups");
        assertFalse(gate.contains("if (!hasOpenWork) {"),
                "the same seal in block form is still the regression");
        assertTrue(gate.contains("still need flushing even when nothing is currently open"),
                "the seat keeps the rule's reason: pre-closed groups flush with nothing open");
    }

    /**
     * Structural exception: the gate's behaviour is executed above, but the exact composition of
     * the open-work test (mesh, lease, glyph run - and never the queue folded in) is a shape
     * property of the conjunction; a term silently re-added to it would not fail the behavioural
     * tests in every scenario. It remains a source pin.
     */
    @Test
    void openWorkIsTheOpenShapesOnlyNeverTheQueue() throws IOException {
        String gate = flushGate(source());
        int start = gate.indexOf("boolean hasOpenWork =");
        assertTrue(start >= 0, "the gate computes its open-work test");
        int end = gate.indexOf(";", start);
        String openWork = gate.substring(start, end);
        assertTrue(openWork.contains("this.currentImmediateMesh != null"),
                "an open mesh is open work");
        assertTrue(openWork.contains("this.currentGeometryLease != null"),
                "an open geometry lease is open work");
        assertTrue(openWork.contains("this.fontBatch.facet$hasPendingWork()"),
                "a held glyph run is open work");
        assertFalse(openWork.contains("immediateGroups"),
                "the queue must not be folded into the open-work test: queued groups"
                        + " are the thing the gate exists to let through");
    }

    // ---- Execution tests ---------------------------------------------------------

    // The gate is pure CPU logic in front of the group flush, and a queued group is processed
    // through the recorder's own CPU paths (here: the replacement-announced drop, the same path
    // DrawpathBatchCountingWiringTest drives), so the contract is executed end to end: in the
    // regression form the queue would stay sealed behind "nothing is open" and none of these
    // observations could move.

    @Test
    void aQueuedGroupReachesTheFlushWithoutAnythingOpening() throws ReflectiveOperationException {
        Lane2ImmediateRecorder funnel = harness();
        assertEquals(0L, funnel.flushBeforeGlDrawWithGroups, "no flush yet");

        ImmediateGroup group = TestInstances.allocate(ImmediateGroup.class);
        group.formatId = 1;
        group.batches = 3;
        funnel.immediateGroups.add(group);
        funnel.targetRegistry.noteReplacementAnnounced();

        funnel.flushPendingBeforeGlDraw();

        assertTrue(funnel.immediateGroups.isEmpty(),
                "the queued group is flushed even though nothing was ever open -"
                        + " in A7's regression form it would stay sealed in the queue");
        assertEquals(1L, funnel.flushBeforeGlDrawWithGroups,
                "the call reached the group flush proper");
        assertEquals(3L, funnel.postAcceptDroppedByFormat[1],
                "the group's batches were processed (here: dropped under the announced replacement)");
    }

    @Test
    void openWorkCarriesTheCallPastTheGateWithAnEmptyQueue() throws ReflectiveOperationException {
        Lane2ImmediateRecorder funnel = harness();

        // An open mesh is open work; the queue stays empty. The gate must still pass. The mesh
        // is a shell with nothing recorded, so the close path has no group to emit - what is
        // tested here is only that the call passes the gate into the group flush.
        Field meshField = Lane2ImmediateRecorder.class.getDeclaredField("currentImmediateMesh");
        meshField.setAccessible(true);
        meshField.set(funnel, TestInstances.allocate(VulkanDynamicMesh.class));

        funnel.flushPendingBeforeGlDraw();

        // Proof the call passed the gate rather than returning early: the close path ran and
        // consumed the open mesh. Had the mesh not counted as open work, the conjunction's early
        // return would have left it open.
        try {
            assertEquals(null, meshField.get(funnel),
                    "an open mesh is open work: the gate passed and the close path consumed it");
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void nothingOpenAndNothingQueuedReturnsBeforeTheGroupFlush() throws ReflectiveOperationException {
        Lane2ImmediateRecorder funnel = harness();

        funnel.flushPendingBeforeGlDraw();

        assertEquals(0L, funnel.flushBeforeGlDrawWithGroups,
                "the conjunction's early return: nothing open AND nothing queued");
    }

    private static Lane2ImmediateRecorder harness() {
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
            return funnel;
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void setField(Object target, String name, Object value) throws ReflectiveOperationException {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    // ---- Documented structural exception (docs/test-contracts.md) -------------------

    /** The flush entry's head: from its signature through the group-flush counter. */
    private static String flushGate(String source) {
        String counter = "this.flushBeforeGlDrawWithGroups++;";
        int start = source.indexOf("void flushPendingBeforeGlDraw() {");
        assertTrue(start >= 0, "flushPendingBeforeGlDraw exists");
        int end = source.indexOf(counter, start);
        assertTrue(end > start, "the gate's head reaches the group-flush counter");
        return source.substring(start, end + counter.length());
    }

    private static String source() throws IOException {
        return Files.readString(sourcePath(
                "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java"));
    }

    private static Path sourcePath(String repoRelative) {
        Path direct = Paths.get(repoRelative);
        if (Files.exists(direct)) {
            return direct;
        }
        Path fromModule = Paths.get("..").resolve(repoRelative);
        if (Files.exists(fromModule)) {
            return fromModule;
        }
        throw new IllegalStateException(
                "cannot locate " + repoRelative + " from " + Paths.get("").toAbsolutePath());
    }
}
