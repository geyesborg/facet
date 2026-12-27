package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.vulkan.hal.PresentEngine;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.lwjgl.vulkan.KHRSurface.VK_ERROR_SURFACE_LOST_KHR;
import static org.lwjgl.vulkan.KHRSwapchain.VK_ERROR_OUT_OF_DATE_KHR;
import static org.lwjgl.vulkan.KHRSwapchain.VK_SUBOPTIMAL_KHR;
import static org.lwjgl.vulkan.VK10.VK_ERROR_DEVICE_LOST;
import static org.lwjgl.vulkan.VK10.VK_ERROR_INITIALIZATION_FAILED;
import static org.lwjgl.vulkan.VK10.VK_ERROR_OUT_OF_HOST_MEMORY;
import static org.lwjgl.vulkan.VK10.VK_NOT_READY;
import static org.lwjgl.vulkan.VK10.VK_NULL_HANDLE;
import static org.lwjgl.vulkan.VK10.VK_SUCCESS;
import static org.lwjgl.vulkan.VK10.VK_TIMEOUT;

/**
 * Issue #6771: the speculative non-blocking pre-acquire's failure branch used to drop its slot
 * ownership and nothing else. An acquire that succeeded with an out-of-range image index left its
 * semaphore signaled for a later reuse, and a fatal async verdict was never carried to the caller's
 * recovery latch. The classification and the engine's separate result are pinned behaviorally; the
 * seat's semaphore replacement and verdict wiring are pinned by source, the idiom the adjacent
 * device-bound present contracts use.
 */
class PreAcquireFailureSemaphoreContractTest {

    private static final String FRAME_TARGET_SOURCE =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/GllessFrameTarget.java";
    private static final String PRESENT_ENGINE_SOURCE =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/hal/PresentEngine.java";

    @Test
    void outOfRangeSuccessMapsToOutOfDateAndFatalResultsAreCarried() {
        assertEquals(VK_ERROR_OUT_OF_DATE_KHR,
                GllessFrameTarget.facet$preAcquireVerdict(VK_SUCCESS),
                "an acquire whose index was rejected is an out-of-date generation");
        assertEquals(VK_ERROR_OUT_OF_DATE_KHR,
                GllessFrameTarget.facet$preAcquireVerdict(VK_SUBOPTIMAL_KHR),
                "a suboptimal acquire whose index was rejected is still out-of-date");
        assertEquals(VK_ERROR_OUT_OF_DATE_KHR,
                GllessFrameTarget.facet$preAcquireVerdict(VK_ERROR_OUT_OF_DATE_KHR));
        assertEquals(VK_ERROR_SURFACE_LOST_KHR,
                GllessFrameTarget.facet$preAcquireVerdict(VK_ERROR_SURFACE_LOST_KHR));
        assertEquals(VK_ERROR_DEVICE_LOST,
                GllessFrameTarget.facet$preAcquireVerdict(VK_ERROR_DEVICE_LOST));
    }

    @Test
    void nonFatalAndNoImageResultsCarryNoVerdict() {
        for (int result : new int[] {VK_TIMEOUT, VK_NOT_READY, VK_ERROR_OUT_OF_HOST_MEMORY,
                VK_ERROR_INITIALIZATION_FAILED}) {
            int verdict = GllessFrameTarget.facet$preAcquireVerdict(result);
            assertEquals(result, verdict);
            assertFalse(GllessFrameTarget.facet$isFatalBorrowVerdict(verdict),
                    "result " + result + " is not a recovery verdict");
        }
    }

    @Test
    void thePreAcquireFailureSeatReplacesTheSemaphoreAndRecordsTheVerdict() throws IOException {
        String target = readRepoFile(FRAME_TARGET_SOURCE).replace("\r\n", "\n");
        int method = target.indexOf("public boolean tryPreAcquireNextPresentImage(");
        assertTrue(method >= 0, "the async pre-acquire seat exists");
        int methodEnd = target.indexOf("static int facet$preAcquireVerdict", method);
        assertTrue(methodEnd > method, "the pre-acquire seat ends before the verdict helper");
        String seat = target.substring(method, methodEnd);
        int nullBranch = seat.indexOf("if (borrowed == null)");
        assertTrue(nullBranch >= 0, "the failed pre-acquire branch exists");
        int installBranch = seat.indexOf("if (this.deleted || !borrowed.isValid())", nullBranch);
        assertTrue(installBranch > nullBranch, "the install branch follows the failure branch");
        String failure = seat.substring(nullBranch, installBranch);
        int attempt = seat.indexOf("tryAcquireNextImageNonBlocking(");
        int attemptRead = seat.indexOf("int attemptResult = engine.lastTryAcquireResult();");
        assertTrue(attempt >= 0 && attemptRead > attempt && attemptRead < nullBranch,
                "the failed pre-acquire reads the result of its own attempted acquire");
        assertTrue(failure.contains("this.presentAcquireOwnerImage[slot] = -1L"),
                "the failed pre-acquire releases its slot ownership");
        assertTrue(failure.contains("replacePresentAcquireSemaphore(slot)"),
                "the failed pre-acquire replaces the slot's semaphore");
        assertFalse(failure.contains("drainUnconsumedAcquire"),
                "the failure branch must not drain the orphaned signal on the present worker: the job "
                        + "that runs the hook is still counted in flight, so the drain's flush would wait "
                        + "for that same worker until the stall bound or permanently");
        assertFalse(seat.contains("drainUnconsumedAcquire"),
                "no pre-acquire failure or stale path drains the orphaned signal on the present worker");
        assertFalse(seat.contains("flushBatchedSubmits"),
                "the present worker never flushes batched submits from inside its own in-flight job");
        assertFalse(seat.contains("await"),
                "the present worker never waits for async present idleness from inside its own in-flight job");
        assertTrue(failure.contains("facet$preAcquireVerdict(attemptResult)"),
                "the attempted result is classified into a verdict");
        assertTrue(failure.contains("facet$isFatalBorrowVerdict(verdict)"),
                "only a fatal verdict is carried");
        assertTrue(failure.contains("this.pendingBorrowAcquireVerdict = verdict"),
                "the fatal verdict is kept for the caller");
        assertTrue(failure.contains("attemptResult != VK_TIMEOUT && attemptResult != VK_NOT_READY"),
                "a no-image timeout keeps its semaphore instead of churning a replacement");
    }

    @Test
    void theVerdictConsumptionIsSerializedAgainstTheAsyncWriter() throws IOException {
        String target = readRepoFile(FRAME_TARGET_SOURCE).replace("\r\n", "\n");
        int take = target.indexOf("public int facet$takeBorrowAcquireVerdict()");
        assertTrue(take >= 0, "the verdict consume method exists");
        int next = target.indexOf("private PresentEngine.BorrowedImage livePresentBorrow()", take);
        assertTrue(next > take, "the live borrow snapshot follows the verdict consume method");
        String body = target.substring(take, next);
        assertTrue(body.contains("synchronized (this.presentAcquireLock)"),
                "the consume side locks the same monitor the pre-acquire writer holds");
    }

    @Test
    void theNonBlockingAcquireRecordsItsOwnResultWithoutTouchingLastAcquireResult() throws IOException {
        String engine = readRepoFile(PRESENT_ENGINE_SOURCE).replace("\r\n", "\n");
        int method = engine.indexOf("public BorrowedImage tryAcquireNextImageNonBlocking(");
        assertTrue(method >= 0, "the non-blocking acquire exists");
        int end = engine.indexOf("public int present(BorrowedImage image", method);
        assertTrue(end > method, "the non-blocking acquire ends before present");
        String body = engine.substring(method, end);
        assertTrue(body.contains("this.lastTryAcquireResult = result;"),
                "the attempt's raw VkResult is recorded");
        assertFalse(body.contains("this.lastAcquireResult ="),
                "the non-blocking acquire never overwrites the synchronous verdict");
        assertTrue(engine.contains("public int lastTryAcquireResult()"),
                "the dedicated result is readable without touching lastAcquireResult");
    }

    @Test
    void theNonBlockingAcquireResultIsSeparateFromTheSynchronousVerdict() {
        PresentEngine engine = new PresentEngine(null, null);
        engine.adoptSwapchain(0xAA, new long[] {11}, new long[] {21});
        assertEquals(VK_SUCCESS, engine.lastAcquireResult());
        assertNull(engine.tryAcquireNextImageNonBlocking(VK_NULL_HANDLE, 0));
        assertEquals(VK_ERROR_OUT_OF_DATE_KHR, engine.lastTryAcquireResult(),
                "a no-device run records its own attempted result");
        assertEquals(VK_SUCCESS, engine.lastAcquireResult(),
                "the speculative attempt leaves the synchronous verdict untouched");
    }

    private static String readRepoFile(String repoRelative) throws IOException {
        return Files.readString(findRepoFile(repoRelative));
    }

    private static Path findRepoFile(String repoRelative) {
        Path direct = Paths.get(repoRelative);
        if (Files.exists(direct)) {
            return direct;
        }
        Path fromModule = Paths.get("..").resolve(repoRelative);
        if (Files.exists(fromModule)) {
            return fromModule;
        }
        throw new IllegalStateException("cannot locate " + repoRelative + " from "
                + Paths.get("").toAbsolutePath());
    }
}
