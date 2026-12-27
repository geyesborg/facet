package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;
import org.lwjgl.vulkan.KHRSwapchain;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.soutalab.facet.vulkan.hal.PresentEngine;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Issue #1879, the VUID-vkCmdBeginRendering-pRenderingInfo-09592 first-cycle residue after
 * PR #1944 (measured by the q-facet-v040-2078 leg: four first-cycle violations, one per
 * swapchain image, all in buffers submitted by the async present submitter).
 * <p>
 * PR #1944 recorded the present-borrow acquire at the Lane 1 stream's begin and at the
 * pipelined packet buffer's begin. The remaining begins into the borrowed swapchain image
 * reach the queue through other entrances: the {@code VulkanDynamicRendering} funnel (the
 * backend adapter's pass begin/resume, the DirectGL sink's resume, and synchronous pack
 * executor stages over the seated swapchain targets) and the Lane 2 window begin with its
 * two splice resume begins. Each of those render-thread entrances must record the
 * view-guarded {@code FrameCoordinator.recordBorrowAcquireAtBeginRenderingAny} ahead of
 * its {@code vkCmdBeginRendering}, into the very buffer that declares the attachment, so the
 * UNDEFINED / PRESENT_SRC_KHR to COLOR_ATTACHMENT_OPTIMAL transition is part of that
 * buffer's own submission. Off-thread workers ({@code PipelinedRenderThread} and
 * {@code Facet-Pack-Worker}) must never decide from or mutate the shared layout; their
 * acquire is settled on the render thread ahead of the hand-off (issue #3973 and its
 * pack-worker twin).
 * <p>
 * This is a source-shape contract test: the property under test is the recording order at
 * named seats in the source (an acquire call textually ahead of the begin it guards), which
 * no device-free execution can observe, because the guarded call is a no-op unless a live
 * present borrow and a Vulkan device stand behind it. It follows the shape of
 * {@code DrawpathPresentBundleContractTest}. The pure decision the guard applies
 * ({@code FrameCoordinator.needsBorrowAcquire}) is executed directly in
 * {@code WaitingMainClearTest}.
 */
class BorrowAcquireBeginRenderingEntrancesContractTest {

    private static String source(String relative) throws IOException {
        String repoRelative = "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/" + relative;
        Path path = Path.of(repoRelative);
        if (!Files.exists(path)) {
            path = Path.of("..").resolve(repoRelative);
        }
        return Files.readString(path).replace("\r\n", "\n");
    }

    private static void assertAcquireAheadOfBegin(String source, String beginNeedle, String seat) {
        int begin = source.indexOf(beginNeedle);
        assertTrue(begin > 0, seat + ": begin site not found");
        int acquire = source.lastIndexOf("recordBorrowAcquireAtBeginRenderingAny", begin);
        assertTrue(acquire > 0, seat + ": no borrow-acquire record ahead of the begin");
        String between = source.substring(acquire, begin);
        assertTrue(!between.contains("vkCmdBeginRendering"),
                seat + ": another begin sits between the acquire record and the begin it guards");
    }

    @Test
    void dynamicRenderingFunnelRecordsBorrowAcquireAheadOfItsBegin() throws IOException {
        String source = source("hal/VulkanDynamicRendering.java");
        assertAcquireAheadOfBegin(source, "VK13.vkCmdBeginRendering(cmd, rendering)",
                "VulkanDynamicRendering.beginRendering");
    }

    @Test
    void lane2WindowBeginRecordsBorrowAcquireAheadOfItsBegin() throws IOException {
        String source = source("Lane2ImmediateRecorder.java");
        assertAcquireAheadOfBegin(source, "VK13.vkCmdBeginRendering(this.frame.commandBuffer, begin)",
                "Lane2ImmediateRecorder window begin");
    }

    @Test
    void hudCacheCompositeRecordsBorrowAcquireAheadOfItsBegin() throws IOException {
        // The residue measured after PR #1950 (facet-1950accept2-1217 leg, 10 hits):
        // the composite funnel records no transition of its destination view, so a
        // caller whose acquire landed in another buffer of the frame left the
        // borrowed image at PRESENT_SRC_KHR for this begin.
        String source = source("HudCacheCompositePass.java");
        assertAcquireAheadOfBegin(source, "vkCmdBeginRendering(cmd, rendering);",
                "HudCacheCompositePass.recordInto");
    }

    @Test
    void maskedClearDrawRecordsBorrowAcquireAheadOfItsColorBegin() throws IOException {
        String source = source("MaskedClearDraw.java");
        assertAcquireAheadOfBegin(source, "vkCmdBeginRendering(cmd, rendering);",
                "MaskedClearDraw.recordDynamic");
    }

    @Test
    void lane2SpliceResumesRecordBorrowAcquireAheadOfTheirBegins() throws IOException {
        String source = source("Lane2ImmediateRecorder.java");
        assertAcquireAheadOfBegin(source, "VK13.vkCmdBeginRendering(this.frame.commandBuffer, resume)",
                "Lane2ImmediateRecorder splice fallback resume");
        assertAcquireAheadOfBegin(source, "VK13.vkCmdBeginRendering(next, resume)",
                "Lane2ImmediateRecorder splice auxiliary resume");
    }

    /**
     * Issue #3973: the worker records its buffer at any time after the hand-off, also after the render thread has
     * folded the present transition into a buffer that is submitted later. The tracked layout then reads
     * PRESENT_SRC_KHR while the worker's buffer still runs ahead of the fold (VUID-vkCmdDraw-None-09600), so the
     * worker must not decide from it.
     */
    @Test
    void pipelinedWorkerLeavesTheBorrowAcquireToTheRenderThread() throws IOException {
        String source = source("PipelinedRenderThread.java");
        int start = source.indexOf("private void recordPacketVulkan(");
        int begin = source.indexOf("VK13.vkCmdBeginRendering(cmd, rendering)", start);
        assertTrue(start > 0 && begin > start, "the worker's begin site not found");
        assertFalse(source.contains("FrameCoordinator.recordBorrowAcquireAtBeginRenderingAny("),
                "the worker reads and advances a layout the render thread has already moved on");
    }

    /** Issue #3973: the hand-off records the acquire the worker's begin needs, into the buffer submitted before it. */
    @Test
    void lane2SpliceRecordsTheBorrowAcquireAheadOfTheWorkerBuffer() throws IOException {
        String source = source("Lane2ImmediateRecorder.java");
        int splice = source.indexOf("this.frame.spliceExternalPrimary(recording, ticket)");
        assertTrue(splice > 0, "the hand-off's splice not found");
        int commit = source.lastIndexOf("long ticket = rt.commitPacket(p);", splice);
        int passEnd = source.lastIndexOf("VulkanDynamicRendering.endRendering(this.frame.commandBuffer)", splice);
        assertTrue(commit > passEnd, "the render thread gets the packet before its buffer can be submitted");
        int acquire = source.lastIndexOf("FrameCoordinator.recordBorrowAcquireAtBeginRenderingAny(", splice);
        assertTrue(passEnd > 0 && acquire > passEnd,
                "the acquire has to follow the pass end and precede the splice that queues the worker's buffer");
        assertTrue(source.substring(acquire, splice).contains("this.frame.commandBuffer, colorView)"),
                "the acquire belongs in the buffer the splice submits ahead of the worker's");
    }

    /**
     * Issue #3973 pack-worker twin (q-facet-shadow-0135 / q-facet-shadow-0136):
     * {@code FrameCoordinator.isBorrowAcquireOwnerThread} admits only the render thread that owns
     * an open unified frame buffer, rejecting off-thread workers ({@code Facet-Pack-Worker},
     * {@code PipelinedRenderThread}) and post-close callers.
     */
    @Test
    void borrowAcquireOwnerThreadPredicateRejectsWorkersAndClosedFrames() {
        Thread renderThread = Thread.currentThread();
        Thread workerThread = new Thread(() -> {}, "Facet-Pack-Worker");
        assertTrue(FrameCoordinator.isBorrowAcquireOwnerThread(renderThread, true, renderThread),
                "open frame buffer on its owning render thread is allowed");
        assertFalse(FrameCoordinator.isBorrowAcquireOwnerThread(renderThread, true, workerThread),
                "an off-thread worker must never read or mutate the shared borrow layout");
        assertFalse(FrameCoordinator.isBorrowAcquireOwnerThread(renderThread, false, renderThread),
                "a closed frame buffer (post-present-fold) must not trigger a borrow acquire");
        assertFalse(FrameCoordinator.isBorrowAcquireOwnerThread(null, true, renderThread),
                "a frame with no owner thread must not trigger a borrow acquire");
        assertFalse(FrameCoordinator.isBorrowAcquireOwnerThread(null, false, workerThread),
                "a worker after frame close must not trigger a borrow acquire");
    }

    /**
     * Behavioral reproduction of the {@code Facet-Pack-Worker} VUID-vkCmdDraw-None-09600 race:
     * when the borrowed swapchain colour image has already been folded to {@code PRESENT_SRC_KHR},
     * calling {@code recordBorrowAcquireAtBeginRenderingAny} from {@code Facet-Pack-Worker} (both
     * while the frame buffer is open on the render thread and after {@code facet$finishFrameBuffer}
     * closes it) must be a no-op and must never call {@code target.recordAcquireBarriers}.
     */
    @Test
    void recordBorrowAcquireAtBeginRenderingAnyIsNoOpOnPackWorkerAndAfterFrameClose() throws Exception {
        final long borrowedView = 0x2AF0_0000_02AFL;
        FrameCoordinator authority = TestInstances.allocate(FrameCoordinator.class);
        Lane2ImmediateRecorder funnel = TestInstances.allocate(Lane2ImmediateRecorder.class);
        GllessFrameTarget target = TestInstances.allocate(GllessFrameTarget.class);
        PresentEngine engine = TestInstances.allocate(PresentEngine.class);
        PresentEngine.BorrowedImage borrow = TestInstances.allocate(PresentEngine.BorrowedImage.class);
        VkCommandBuffer dummyCmd = TestInstances.allocate(VkCommandBuffer.class);

        setField(PresentEngine.BorrowedImage.class, borrow, "owner", engine);
        setField(PresentEngine.BorrowedImage.class, borrow, "view", borrowedView);
        setField(PresentEngine.BorrowedImage.class, borrow, "valid", true);
        setField(GllessFrameTarget.class, target, "presentBorrow", borrow);
        setField(GllessFrameTarget.class, target, "colorImageLayout",
                KHRSwapchain.VK_IMAGE_LAYOUT_PRESENT_SRC_KHR);
        setField(Lane2ImmediateRecorder.class, funnel, "frameTarget", target);
        setField(FrameCoordinator.class, authority, "funnel", funnel);
        authority.frameBufferOwnerThread = Thread.currentThread();
        authority.frameBufferOpen = true;

        Field authorityField = FrameCoordinator.class.getDeclaredField("packWindowAuthority");
        authorityField.setAccessible(true);
        Object previousAuthority = authorityField.get(null);
        authorityField.set(null, authority);
        try {
            // 1. Off-thread worker while render thread owns the open frame buffer: must be a no-op.
            AtomicReference<Throwable> workerFailure = new AtomicReference<>();
            Thread packWorker = new Thread(() -> {
                try {
                    FrameCoordinator.recordBorrowAcquireAtBeginRenderingAny(dummyCmd, borrowedView);
                } catch (Throwable t) {
                    workerFailure.set(t);
                }
            }, "Facet-Pack-Worker");
            packWorker.start();
            packWorker.join(5_000L);
            assertFalse(packWorker.isAlive(), "Facet-Pack-Worker test thread did not finish");
            assertNull(workerFailure.get(),
                    "off-thread Facet-Pack-Worker must return before touching GllessFrameTarget");
            assertEquals(KHRSwapchain.VK_IMAGE_LAYOUT_PRESENT_SRC_KHR, target.colorImageLayout(),
                    "worker call must leave tracked layout untouched");

            // 2. Post-finishFrameBuffer (frameBufferOpen=false, owner=null): must also be a no-op
            //    even on the render thread.
            authority.frameBufferOpen = false;
            authority.frameBufferOwnerThread = null;
            FrameCoordinator.recordBorrowAcquireAtBeginRenderingAny(dummyCmd, borrowedView);
            assertEquals(KHRSwapchain.VK_IMAGE_LAYOUT_PRESENT_SRC_KHR, target.colorImageLayout(),
                    "post-close call must leave tracked layout untouched");

            // 3. Positive control: on the owning render thread while frameBufferOpen=true, the guard
            //    admits the call and reaches target.recordAcquireBarriers (which fails on the
            //    unbacked test target, proving the previous two calls truly stopped at the guard).
            authority.frameBufferOwnerThread = Thread.currentThread();
            authority.frameBufferOpen = true;
            assertThrows(Throwable.class,
                    () -> FrameCoordinator.recordBorrowAcquireAtBeginRenderingAny(dummyCmd, borrowedView),
                    "owning render thread with open frame buffer must pass the guard into acquire");
        } finally {
            authorityField.set(null, previousAuthority);
        }
    }

    /**
     * Source-shape guard for the pack-worker twin of #3973: {@code recordBorrowAcquireAtBeginRenderingAny}
     * enforces owner-thread ownership ahead of reading {@code colorImageLayout}, and
     * {@code beginPackRecording} settles the borrow acquire on the render thread ahead of
     * {@code ShaderPackRuntime.tryPipelinedFinish}'s deferred hand-off to {@code Facet-Pack-Worker}.
     */
    @Test
    void packWorkerBorrowAcquireIsGuardedByOwnerThreadAndSettledBeforeHandoff() throws IOException {
        String coordinator = source("FrameCoordinator.java");
        int methodStart = coordinator.indexOf("public static void recordBorrowAcquireAtBeginRenderingAny(");
        assertTrue(methodStart > 0, "recordBorrowAcquireAtBeginRenderingAny not found");
        int methodEnd = coordinator.indexOf("\n    }", methodStart);
        String methodBody = coordinator.substring(methodStart, methodEnd);
        int ownerCheck = methodBody.indexOf("isBorrowAcquireOwnerThread(");
        int layoutCheck = methodBody.indexOf("needsBorrowAcquire(");
        int acquireCall = methodBody.indexOf("target.recordAcquireBarriers(buffer)");
        assertTrue(ownerCheck > 0 && layoutCheck > ownerCheck && acquireCall > layoutCheck,
                "recordBorrowAcquireAtBeginRenderingAny must gate on owner thread before reading layout or recording barriers");

        int beginPack = coordinator.indexOf("public boolean beginPackRecording(");
        assertTrue(beginPack > 0, "beginPackRecording not found");
        int beginPackEnd = coordinator.indexOf("\n    }", beginPack);
        assertTrue(coordinator.substring(beginPack, beginPackEnd)
                        .contains("target.recordAcquireBarriers(this.commandBuffer);"),
                "beginPackRecording must settle the borrow acquire on the render thread before pack hand-off");

        String runtime = source("pack/ShaderPackRuntime.java");
        int pipelinedStart = runtime.indexOf("private Boolean tryPipelinedFinish(");
        assertTrue(pipelinedStart > 0, "tryPipelinedFinish not found");
        int beginPackCall = runtime.indexOf("sink.beginPackRecording(frameId)", pipelinedStart);
        int workerSubmit = runtime.indexOf("ensurePackWorker(context).submit(packet)", pipelinedStart);
        int deferredBatch = runtime.indexOf("sink.submitDeferredPackBatch(resolver)", pipelinedStart);
        assertTrue(beginPackCall > pipelinedStart && workerSubmit > beginPackCall && deferredBatch > workerSubmit,
                "tryPipelinedFinish must call beginPackRecording on the render thread before submitting to Facet-Pack-Worker");
    }

    private static void setField(Class<?> owner, Object instance, String name, Object value) throws Exception {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        field.set(instance, value);
    }
}
