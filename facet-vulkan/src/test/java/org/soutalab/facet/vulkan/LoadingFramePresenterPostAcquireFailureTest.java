package org.soutalab.facet.vulkan;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.lwjgl.vulkan.KHRSurface.VK_ERROR_SURFACE_LOST_KHR;
import static org.lwjgl.vulkan.KHRSwapchain.VK_ERROR_OUT_OF_DATE_KHR;
import static org.lwjgl.vulkan.KHRSwapchain.VK_SUBOPTIMAL_KHR;
import static org.lwjgl.vulkan.VK10.VK_ERROR_DEVICE_LOST;
import static org.lwjgl.vulkan.VK10.VK_ERROR_OUT_OF_HOST_MEMORY;
import static org.lwjgl.vulkan.VK10.VK_SUCCESS;

/**
 * Issue #6772: after a successful swapchain acquire the slot owns a signalled acquire semaphore and a reset
 * fence until its submission signals the fence and its present consumes the rendered semaphore. A throwing
 * recording/reset/submit check or an unclassified present result leaves those in an undecided state; reusing
 * the slot would wait on an unsignalled fence forever (freeze) or hand an already-signalled binary semaphore to
 * the next acquire/present (invalid Vulkan).
 * <p>
 * The presenter therefore poisons itself on every post-acquire failure and the surface retires the swapchain -
 * the only recovery for an acquired image in the 1.2 baseline - so the next tick builds a fresh presenter. The
 * result classifier is pinned exhaustively, and the wiring is pinned by source like
 * {@link PresentWaitSemaphoreStrandedTest} because the failure paths live inside device-bound Vulkan calls.
 */
class LoadingFramePresenterPostAcquireFailureTest {

    private static final String PRESENTER =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/LoadingFramePresenter.java";
    private static final String SURFACE =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/LoadingScreenSurface.java";

    private static String read(String repoRelative) throws IOException {
        return Files.readString(findRepoFile(repoRelative)).replace("\r\n", "\n");
    }

    /** The present method from its signature to the next method. */
    private static String presentBody(String source) {
        int start = source.indexOf("Result present(BufferedImage picture) {");
        int end = source.indexOf("\n    private void fill(", start);
        assertTrue(start >= 0 && end > start, "the presenter's present method is present");
        return source.substring(start, end);
    }

    private static String surfaceSource() throws IOException {
        return read(SURFACE);
    }

    @Test
    void classifiedResultsLeaveTheSlotReusable() {
        assertFalse(LoadingFramePresenter.presentLeavesSlotUnusable(VK_SUCCESS),
                "a successful present waited its rendered semaphore and signalled its fence");
        assertFalse(LoadingFramePresenter.presentLeavesSlotUnusable(VK_SUBOPTIMAL_KHR),
                "a suboptimal present still presented and consumed its wait");
        assertFalse(LoadingFramePresenter.presentLeavesSlotUnusable(VK_ERROR_OUT_OF_DATE_KHR),
                "out-of-date retires the swapchain and rebuilds the presenter");
    }

    @Test
    void everyOtherPresentResultPoisonsTheSlot() {
        // Exhaustive over the plausible VkResult range: only the two successes and out-of-date keep
        // the slot reusable. Every other code - classified or not, known or future - must poison.
        Set<Integer> reusable = Set.of(VK_SUCCESS, VK_SUBOPTIMAL_KHR, VK_ERROR_OUT_OF_DATE_KHR);
        for (int result = -200; result <= 200; result++) {
            assertEquals(!reusable.contains(result),
                    LoadingFramePresenter.presentLeavesSlotUnusable(result),
                    "present result " + result + " classification");
        }
        assertTrue(LoadingFramePresenter.presentLeavesSlotUnusable(VK_ERROR_SURFACE_LOST_KHR));
        assertTrue(LoadingFramePresenter.presentLeavesSlotUnusable(VK_ERROR_DEVICE_LOST));
        assertTrue(LoadingFramePresenter.presentLeavesSlotUnusable(VK_ERROR_OUT_OF_HOST_MEMORY));
        assertTrue(LoadingFramePresenter.presentLeavesSlotUnusable(Integer.MIN_VALUE));
        assertTrue(LoadingFramePresenter.presentLeavesSlotUnusable(Integer.MAX_VALUE));
    }

    @Test
    void busyAndOutOfDateKeepTheirResults() throws IOException {
        String present = presentBody(read(PRESENTER));
        int acquired = present.indexOf("int image = index.get(0);");
        assertTrue(acquired > 0, "the image index is read after the acquire");
        String beforeAcquireState = present.substring(0, acquired);
        assertTrue(beforeAcquireState.contains("return Result.BUSY;"),
                "the fence wait and acquire timeout still report BUSY");
        assertTrue(beforeAcquireState.contains("return Result.STALE;"),
                "an out-of-date acquire still reports STALE");
        assertTrue(beforeAcquireState.contains("return Result.FAILED;"),
                "an acquire error still reports FAILED before any image is owned");
        String afterAcquire = present.substring(acquired);
        assertTrue(afterAcquire.contains("if (result == VK_ERROR_OUT_OF_DATE_KHR) {\n"
                        + "                    return Result.STALE;\n"
                        + "                }"),
                "an out-of-date present still reports STALE without poisoning");
        assertTrue(afterAcquire.contains("return Result.PRESENTED;"),
                "a successful or suboptimal present still reports PRESENTED");
    }

    @Test
    void aPoisonedPresenterNeverWaitsOrAcquiresAgain() throws IOException {
        String source = read(PRESENTER);
        String present = presentBody(source);
        int guard = present.indexOf("if (this.poisoned) {");
        int wait = present.indexOf("vkWaitForFences(");
        int acquire = present.indexOf("vkAcquireNextImageKHR(");
        assertTrue(guard >= 0, "present checks the poisoned state");
        assertTrue(guard < wait && wait < acquire,
                "the poisoned guard runs before the slot's fence wait and acquire semaphore");
        String guarded = present.substring(guard, wait);
        assertTrue(guarded.contains("return Result.FAILED;"),
                "a poisoned presenter fails without touching its stranded slots");
        assertTrue(source.contains("boolean poisoned() {"),
                "the surface can observe that the presenter must be replaced");
    }

    @Test
    void everyStageAfterTheAcquireIsInsideThePoisoningCatch() throws IOException {
        String present = presentBody(read(PRESENTER));
        int acquired = present.indexOf("int image = index.get(0);");
        int tryStart = present.indexOf("try {", acquired);
        int catchStart = present.indexOf("} catch (RuntimeException | LinkageError error) {", tryStart);
        assertTrue(acquired >= 0 && tryStart > acquired && catchStart > tryStart,
                "everything after the acquire is guarded by a try/catch");
        String guarded = present.substring(tryStart, catchStart);
        for (String stage : List.of(
                "fill(picture",
                "check(vkBeginCommandBuffer",
                "vkCmdCopyBufferToImage",
                "check(vkEndCommandBuffer",
                "check(vkResetFences",
                "context.queueAccess().submit",
                "context.queueAccess().present",
                "presentLeavesSlotUnusable(result)")) {
            assertTrue(guarded.contains(stage),
                    "stage after the acquire is covered by the poisoning handler: " + stage);
        }
        int poison = present.indexOf("this.poisoned = true;", catchStart);
        int rethrow = present.indexOf("throw error;", catchStart);
        assertTrue(poison > catchStart && rethrow > poison,
                "a throwing begin/end/reset/submit/present check poisons the presenter before rethrowing");
        assertTrue(guarded.contains("this.poisoned = true;"),
                "an unclassified present result also poisons the presenter");
    }

    @Test
    void surfaceRetiresTheSwapchainAndBuildsAFreshPresenterAfterPoisoning() throws IOException {
        String surface = surfaceSource();
        int failedCase = surface.indexOf("case FAILED -> {");
        assertTrue(failedCase >= 0, "the surface handles FAILED");
        int nextCaseEnd = surface.indexOf("}", failedCase);
        String failed = surface.substring(failedCase, nextCaseEnd);
        assertTrue(failed.contains("presenter.poisoned()"),
                "a poisoned presenter is not retried in place");
        assertTrue(failed.contains("retirePoisonedBackground("),
                "a poisoned presenter is retired so its swapchain is rebuilt");
        int catchStart = surface.indexOf("} catch (RuntimeException | LinkageError error) {", failedCase);
        int poisonedCatch = surface.indexOf("if (presenter.poisoned()) {", catchStart);
        assertTrue(poisonedCatch > catchStart && poisonedCatch < catchStart + 200,
                "a throwing post-acquire check also retires the poisoned presenter");
        assertTrue(surface.contains("this.backgroundStale = true;"),
                "the retirement marks the presenter stale for the next tick");
        int retire = surface.indexOf("private long retirePoisonedBackground(");
        assertTrue(retire >= 0, "the retirement helper is present");
        int retireEnd = surface.indexOf("\n    /**", retire);
        String helper = surface.substring(retire, retireEnd);
        assertTrue(helper.contains("this.backgroundStale = true;"),
                "a poisoned failure asks the next tick to rebuild the swapchain and presenter");
        assertTrue(helper.contains("MAX_BACKGROUND_FAILURES"),
                "repeated poisoned rebuilds are bounded and fall back to the client thread");
        assertTrue(surface.contains("live.noteLoadingRebuildNeeded();"),
                "the stale verdict asks the swapchain to retire");
        int waitIdle = surface.indexOf("queueAccess().waitIdle(", retire);
        int delete = surface.indexOf("presenter.delete();", waitIdle);
        assertTrue(waitIdle > 0 && delete > waitIdle,
                "stopBackground drains the queue before deleting the poisoned presenter");
    }

    @Test
    void terminalPoisonedFailureStillRequestsSwapchainRetirement() throws IOException {
        String surface = surfaceSource();
        int retire = surface.indexOf("private long retirePoisonedBackground(");
        int retireEnd = surface.indexOf("\n    /**", retire);
        assertTrue(retire >= 0 && retireEnd > retire, "the retirement helper is present");
        String helper = surface.substring(retire, retireEnd);
        int stale = helper.indexOf("this.backgroundStale = true;");
        int bound = helper.indexOf("if (++this.backgroundPoisonFailures >= MAX_BACKGROUND_FAILURES)");
        int failure = helper.indexOf("this.backgroundFailure = error;");
        assertTrue(stale >= 0 && bound > stale,
                "every poisoned retirement - including the terminal fallback - marks the swapchain stale");
        assertTrue(failure > bound,
                "the terminal branch still records the worker failure at the bound");
        int requestStart = surface.indexOf("private boolean requestBackgroundRetirement(");
        int requestEnd = surface.indexOf("\n    /**", requestStart);
        assertTrue(requestStart > retire && requestEnd > requestStart,
                "the client-thread retirement helper is present");
        String request = surface.substring(requestStart, requestEnd);
        assertTrue(request.contains("if (live != null) live.noteLoadingRebuildNeeded();"),
                "the live swapchain is asked to rebuild when the next tick observes the verdict");
        assertTrue(request.contains("this.backgroundSwapchain.noteLoadingRebuildNeeded();"),
                "the swapchain that fed the poisoned presenter is asked to rebuild even without a live argument");
        assertTrue(request.contains("this.backgroundStale = false;"),
                "the retirement request consumes the stale verdict once");
        int stop = surface.indexOf("void stopBackground() {");
        int stopEnd = surface.indexOf("\n    private void refuseBackground(", stop);
        assertTrue(stop > requestStart && stopEnd > stop, "stopBackground is present");
        String stopBody = surface.substring(stop, stopEnd);
        int waitIdle = stopBody.indexOf("queueAccess().waitIdle(");
        int delete = stopBody.indexOf("presenter.delete();");
        int retirement = stopBody.lastIndexOf("requestBackgroundRetirement(null)");
        assertTrue(waitIdle >= 0 && delete > waitIdle && retirement > delete,
                "the stale verdict is consumed after the worker stopped and the presenter is deleted");
        int show = surface.indexOf("boolean showInBackground(");
        int showEnd = surface.indexOf("\n    private VulkanContext backgroundContext;", show);
        assertTrue(show >= 0 && showEnd > show, "showInBackground is present");
        String showBody = surface.substring(show, showEnd);
        assertTrue(showBody.contains("this.backgroundSwapchain = swapchain;"),
                "the presenter's swapchain is remembered for finish/delete retirement");
        assertTrue(showBody.contains("requestBackgroundRetirement(live);"),
                "the next tick consumes the stale verdict through the retirement helper");
        int failureBranch = showBody.indexOf("Throwable failure = this.backgroundFailure;");
        int refuse = showBody.indexOf("refuseBackground(\"the present worker failed: \" + failure);",
                failureBranch);
        assertTrue(refuse > failureBranch,
                "a terminal failure refuses the worker through the path that consumes the stale verdict");
    }

    @Test
    void unconfirmedStopRetainsTheRecordedSwapchainForALateStaleVerdict() throws IOException {
        String surface = surfaceSource();
        int stop = surface.indexOf("void stopBackground() {");
        int stopEnd = surface.indexOf("\n    private void refuseBackground(", stop);
        assertTrue(stop >= 0 && stopEnd > stop, "stopBackground is present");
        String stopBody = surface.substring(stop, stopEnd);
        int workerStopped = stopBody.indexOf("boolean workerStopped = this.backgroundContext.stopPresentIdleTask();");
        int retired = stopBody.indexOf("boolean retired = requestBackgroundRetirement(null);", workerStopped);
        int clear = stopBody.indexOf("this.backgroundSwapchain = null;", retired);
        int unconfirmed = stopBody.indexOf("this.backgroundStopUnconfirmed = true;", clear);
        int refuse = stopBody.indexOf("refuseBackground(\"the present worker did not stop\");", unconfirmed);
        assertTrue(workerStopped >= 0 && retired > workerStopped && clear > retired
                        && unconfirmed > clear && refuse > unconfirmed,
                "an unconfirmed stop retains the recorded swapchain instead of dropping it before the late verdict");
        assertTrue(stopBody.substring(retired, unconfirmed).contains("if (workerStopped || retired) {"),
                "the wrapper is dropped only when the worker stopped or its retirement was requested");
        int unconfirmedBranch = stopBody.indexOf("if (this.backgroundStopUnconfirmed) {", refuse);
        int lateRequest = stopBody.indexOf("if (requestBackgroundRetirement(null)) {", unconfirmedBranch);
        int lateClear = stopBody.indexOf("this.backgroundSwapchain = null;", lateRequest);
        int lateReturn = stopBody.indexOf("return;", lateClear);
        assertTrue(unconfirmedBranch > refuse && lateRequest > unconfirmedBranch
                        && lateClear > lateRequest && lateReturn > lateClear,
                "a late stale verdict consumes the retained wrapper before the later stop drops it");
        int refuseStart = surface.indexOf("private void refuseBackground(String reason) {");
        int refuseEnd = surface.indexOf("\n    /**", refuseStart);
        assertTrue(refuseStart >= 0 && refuseEnd > refuseStart, "refuseBackground is present");
        assertTrue(surface.substring(refuseStart, refuseEnd).contains("stopBackground();"),
                "refuseBackground re-enters stopBackground through the unconfirmed branch that keeps the wrapper");
        int requestStart = surface.indexOf("private boolean requestBackgroundRetirement(");
        int requestEnd = surface.indexOf("\n    /**", requestStart);
        String request = surface.substring(requestStart, requestEnd);
        assertTrue(request.contains("this.backgroundSwapchain.noteLoadingRebuildNeeded();"),
                "the retained wrapper is asked to rebuild when the late stale verdict arrives");
        assertTrue(request.contains("this.backgroundStale = false;"),
                "consuming the late verdict clears it once");
    }

    @Test
    void confirmedStopStillDropsTheRecordedSwapchain() throws IOException {
        String surface = surfaceSource();
        int stop = surface.indexOf("void stopBackground() {");
        int stopEnd = surface.indexOf("\n    private void refuseBackground(", stop);
        String stopBody = surface.substring(stop, stopEnd);
        int waitIdle = stopBody.indexOf("queueAccess().waitIdle(");
        int delete = stopBody.indexOf("presenter.delete();");
        int unconfirmedBranch = stopBody.indexOf("if (this.backgroundStopUnconfirmed) {");
        int bottomRequest = stopBody.lastIndexOf("requestBackgroundRetirement(null)");
        int bottomClear = stopBody.lastIndexOf("this.backgroundSwapchain = null;");
        assertTrue(waitIdle >= 0 && delete > waitIdle, "the presenter is deleted only after the queue is idle");
        assertTrue(unconfirmedBranch > delete && bottomRequest > unconfirmedBranch
                        && bottomClear > bottomRequest,
                "a confirmed stop consumes any stale verdict and drops the recorded swapchain");
    }

    @Test
    void finishAndDeleteConsumeAPendingPoisonedRetirementBeforeTheNextTick() throws IOException {
        String surface = surfaceSource();
        int finish = surface.indexOf("public void finish(BooleanSupplier settleGpu) {");
        int finishEnd = surface.indexOf("\n    /**", finish);
        assertTrue(finish >= 0 && finishEnd > finish, "finish is present");
        assertTrue(surface.substring(finish, finishEnd).contains("stopBackground();"),
                "finish stops the worker through the path that retires the poisoned swapchain");
        int delete = surface.indexOf("public void delete() {");
        assertTrue(delete > finish, "delete is present");
        assertTrue(surface.substring(delete).contains("stopBackground();"),
                "delete stops the worker through the path that retires the poisoned swapchain");
        int stop = surface.indexOf("void stopBackground() {");
        int stopEnd = surface.indexOf("\n    private void refuseBackground(", stop);
        String stopBody = surface.substring(stop, stopEnd);
        assertTrue(stopBody.contains("requestBackgroundRetirement(null);"),
                "stopBackground consumes a pending stale verdict before finish/delete drops the presenter");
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
