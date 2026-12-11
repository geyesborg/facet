package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;
import org.lwjgl.vulkan.VkCommandBuffer;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract test for R-160: once a frame hits {@code SeatCloseReason.ABANDON},
 * subsequent window flushes within the same frame must be suppressed so
 * {@code Lane2ImmediateRecorder} cannot enter a per-window reset/begin recording burst.
 * <p>
 * Converted per docs/test-contracts.md: the suppression itself is executed against the real
 * {@code flushImmediateWindow}. The observable seam is the stalled-device drop path behind the
 * guard: it runs entirely on the CPU (the batches were already cancelled in OpenGL when they
 * were accepted, so the drop touches no device resource), and it only runs if the guard let the
 * call through - a suppressed flush leaves the group queued and counts nothing, a passed guard
 * discards the group and counts the stalled drop. The one assertion that stays structural is
 * the wiring of the two {@code SeatCloseReason.ABANDON} exit paths stamping the field, a
 * call-site shape no execution can prove (documented exception).
 */
class AbandonedFrameFlushGuardContractTest {

    @Test
    void anAbandonedFrameSuppressesTheWindowFlush() throws ReflectiveOperationException {
        Lane2ImmediateRecorder funnel = harness();
        funnel.frame.frameId = 7L;
        funnel.frame.gpuStalled = true;
        ImmediateGroup group = TestInstances.allocate(ImmediateGroup.class);
        group.formatId = 1;
        group.batches = 3;
        funnel.immediateGroups.add(group);
        setField(funnel, "abandonedFrameId", 7L);

        funnel.flushImmediateWindow();

        assertEquals(1, funnel.immediateGroups.size(),
                "the guard short-circuits before anything in the queue is touched");
        assertEquals(0L, funnel.frame.submissionStatistics.stalledGeometryDroppedBatches(),
                "the stalled drop behind the guard never ran - the call returned at the guard, not later");
    }

    @Test
    void aDifferentFrameAbandonDoesNotSuppress() throws ReflectiveOperationException {
        Lane2ImmediateRecorder funnel = harness();
        funnel.frame.frameId = 7L;
        funnel.frame.gpuStalled = true;
        ImmediateGroup group = TestInstances.allocate(ImmediateGroup.class);
        group.formatId = 1;
        group.batches = 3;
        funnel.immediateGroups.add(group);
        setField(funnel, "abandonedFrameId", 6L);

        funnel.flushImmediateWindow();

        assertTrue(funnel.immediateGroups.isEmpty(),
                "a stamp from another frame does not suppress: the flush reached the stalled drop");
        assertEquals(3L, funnel.frame.submissionStatistics.stalledGeometryDroppedBatches(),
                "the stalled drop behind the guard ran and counted the group's batches");
    }

    @Test
    void frameIdZeroIsNeverTreatedAsAbandoned() throws ReflectiveOperationException {
        Lane2ImmediateRecorder funnel = harness();
        // The harness frame starts at id 0, and the guard's condition requires a non-zero id:
        // before the first real frame is stamped, the sentinel values must not suppress anything.
        funnel.frame.gpuStalled = true;
        ImmediateGroup group = TestInstances.allocate(ImmediateGroup.class);
        group.formatId = 1;
        group.batches = 2;
        funnel.immediateGroups.add(group);

        funnel.flushImmediateWindow();

        assertTrue(funnel.immediateGroups.isEmpty(),
                "frame id 0 with the sentinel stamp must not suppress the flush");
        assertEquals(2L, funnel.frame.submissionStatistics.stalledGeometryDroppedBatches());
    }

    /**
     * Structural exception (docs/test-contracts.md): the two
     * {@code SeatCloseReason.ABANDON} exit paths must stamp the field at the moment the frame is
     * abandoned. That is a call-site wiring shape - the field could be stamped early, late or not
     * at all with identical behaviour in every test above - so it stays pinned by source.
     */
    @Test
    void bothAbandonExitPathsStampTheField() throws IOException {
        String source = Files.readString(
                Path.of("src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java"),
                StandardCharsets.UTF_8);
        if (!source.contains("abandonedFrameId")) {
            source = Files.readString(
                    Path.of("facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java"),
                    StandardCharsets.UTF_8);
        }
        assertTrue(source.contains("if (this.abandonedFrameId == this.frame.frameId && this.frame.frameId != 0L) return;"),
                "flushImmediateWindow must short-circuit when the active frame was already abandoned");
        int firstSet = source.indexOf("this.abandonedFrameId = this.frame.frameId;");
        int secondSet = source.indexOf("this.abandonedFrameId = this.frame.frameId;", firstSet + 1);
        assertTrue(firstSet > 0 && secondSet > firstSet,
                "both SeatCloseReason.ABANDON exit paths must record abandonedFrameId");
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
        if (value instanceof Long l) {
            field.setLong(target, l);
        } else {
            field.set(target, value);
        }
    }
}
