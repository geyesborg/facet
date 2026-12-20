package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Regression contracts for #1494 pause-phase Blur defects (q-facet-v040-1942):
 * <ol>
 *   <li>Direct-GL Blur chain-pair clears ({@code Framebuffer.framebufferClear()} ->
 *       {@code Lane2ImmediateRecorder.facet$gameClear} -> {@code GllessFrameTarget.applyGameClearToChainPair})
 *       must close any Lane 3 held main dynamic rendering pass ({@code DirectGlFrameBridge.closeConverterRendering})
 *       before emitting {@code vkCmdPipelineBarrier} / {@code vkCmdClearColorImage} /
 *       {@code vkCmdClearDepthStencilImage}, preventing the 7 dynamic-renderpass VUIDs
 *       ({@code VUID-vkCmdClearColorImage-renderpass}, {@code VUID-vkCmdClearDepthStencilImage-renderpass},
 *       {@code VUID-vkCmdPipelineBarrier-oldLayout-01181}, {@code -None-09553}, {@code -None-09554},
 *       {@code -srcStageMask-09556}, {@code -dependencyFlags-07891}).</li>
 *   <li>When main colour is sampled over a live present borrow ({@code facet$publishFramebufferColorTexture}),
 *       materialize the display-order borrowed image into the owned SAMPLED colour image with a vertical flip
 *       rather than refusing and letting Blur composite a 1-frame pure-black intermediate over main, while
 *       preserving the borrow-bypass latch for subsequent frames and falling back to refusal when
 *       materialization preconditions are not met.</li>
 * </ol>
 */
class PauseBlurClearAndBorrowMaterializeContractTest {

    @Test
    void chainPairClearSeatsCloseConverterRenderingBeforeRecordingClears() throws IOException {
        String targetSrc = readRepoFile("facet-vulkan/src/main/java/org/soutalab/facet/vulkan/GllessFrameTarget.java");

        String applyBody = methodWindow(targetSrc,
                "public boolean applyGameClearToChainPair(long identity, VkCommandBuffer command, int mask,\n"
                        + "            float[] rgba, double depth, int channelMask, int stencilValue)",
                1200);
        int applyClose = applyBody.indexOf("DirectGlFrameBridge.closeConverterRendering(command);");
        int applyClear = applyBody.indexOf("pair.clearWith(command,");
        assertTrue(applyClose >= 0 && applyClear > applyClose,
                "applyGameClearToChainPair must close held Lane 3 rendering before pair.clearWith");

        String clearBody = methodWindow(targetSrc,
                "public void clearChainPair(long identity, VkCommandBuffer command)", 400);
        int clearClose = clearBody.indexOf("DirectGlFrameBridge.closeConverterRendering(command);");
        int clearCall = clearBody.indexOf("pair.clear(command);");
        assertTrue(clearClose >= 0 && clearCall > clearClose,
                "clearChainPair must close held Lane 3 rendering before pair.clear");

        String selfTestBody = methodWindow(targetSrc,
                "public String chainPairSelfTest(long identity, VkCommandBuffer command)", 400);
        int selfTestClose = selfTestBody.indexOf("DirectGlFrameBridge.closeConverterRendering(command);");
        int selfTestCall = selfTestBody.indexOf("pair.selfTest(command);");
        assertTrue(selfTestClose >= 0 && selfTestCall > selfTestClose,
                "chainPairSelfTest must close held Lane 3 rendering before pair.selfTest");

        String recorderSrc = readRepoFile(
                "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java");
        // Window covers the scissor-refusal arm (#1822) ahead of the standalone arm.
        String gameClearBody = methodWindow(recorderSrc, "public void facet$gameClear(int mask, int drawFbo)", 12000);
        int beginFrame = gameClearBody.indexOf("this.frame.beginFrame(false);");
        int closeConverter = gameClearBody.indexOf("DirectGlFrameBridge.closeConverterRendering(this.frame.commandBuffer);",
                beginFrame);
        int applyInRecorder = gameClearBody.indexOf("pairOwner.applyGameClearToChainPair(", beginFrame);
        assertTrue(beginFrame >= 0 && closeConverter > beginFrame && applyInRecorder > closeConverter,
                "facet$gameClear standalone arm must close held Lane 3 rendering after beginFrame and before applyGameClearToChainPair");
    }

    @Test
    void untouchedBorrowPresentGateDecisionTable() {
        // Decision table: semaphore consumption x borrowed-written fact. The semaphore is
        // consume-on-read and is handed to the first submission whatever image it touches, so
        // it must never decide the gate; only the borrowed-written fact does (#1494 residual).
        assertTrue(VulkanSwapchain.facet$borrowPresentUntouched(true, 42L, false),
                "live borrow, semaphore unconsumed, borrowed never written -> untouched");
        assertTrue(VulkanSwapchain.facet$borrowPresentUntouched(true, 0L, false),
                "live borrow, semaphore consumed by an owned-image submission, borrowed never written -> untouched");
        assertFalse(VulkanSwapchain.facet$borrowPresentUntouched(true, 42L, true),
                "live borrow, borrowed written -> touched, present");
        assertFalse(VulkanSwapchain.facet$borrowPresentUntouched(true, 0L, true),
                "live borrow, semaphore consumed and borrowed written -> touched, present");
        assertFalse(VulkanSwapchain.facet$borrowPresentUntouched(false, 42L, false),
                "no live borrow -> the direct-present gate does not apply");
        assertFalse(VulkanSwapchain.facet$borrowPresentUntouched(false, 0L, false),
                "no live borrow and no semaphore -> nothing to gate");
    }

    @Test
    void recordingSnapshotCoversOwnedColorLayoutAndBorrowedWritten() throws IOException {
        String targetSrc = readRepoFile("facet-vulkan/src/main/java/org/soutalab/facet/vulkan/GllessFrameTarget.java");
        String snapBody = methodWindow(targetSrc, "public RecordingSnapshot snapshotRecording(RecordingSnapshot snapshot)", 3000);
        assertTrue(snapBody.contains("snapshot.ownedColorImageLayout = this.ownedColorImageLayout;"),
                "snapshotRecording must save ownedColorImageLayout so a discarded recording cannot leave it advanced");
        assertTrue(snapBody.contains("snapshot.borrowedColorWritten = this.borrowedColorWritten;"),
                "snapshotRecording must save the borrowed-written fact");
        String rollBody = methodWindow(targetSrc, "public void rollbackRecording(RecordingSnapshot snapshot)", 2000);
        assertTrue(rollBody.contains("this.ownedColorImageLayout = snapshot.ownedColorImageLayout;"),
                "rollbackRecording must restore ownedColorImageLayout (the VUID-01197 residual seat)");
        assertTrue(rollBody.contains("this.borrowedColorWritten = snapshot.borrowedColorWritten;"),
                "rollbackRecording must restore the borrowed-written fact");
        String acquireBody = methodWindow(targetSrc, "public void recordAcquireBarriers(VkCommandBuffer commandBuffer, boolean frameImageAttached)", 3000);
        assertTrue(acquireBody.contains("this.borrowedColorWritten = true;"),
                "recordAcquireBarriers must set the borrowed-written fact for attached windows under a live borrow");
    }

    // Source-shape check (allowed per AGENTS.md: the wiring itself is the contract - the
    // gate must sit in facet$presentDirect after the consume-on-read of the acquire
    // semaphore and before any transition recording or present of the borrowed image,
    // and an untouched borrow must leave through the retire recovery, never a present).
    @Test
    void presentDirectGatesUntouchedBorrowBeforePresenting() throws IOException {
        String swapchainSrc = readRepoFile(
                "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanSwapchain.java");
        String body = methodWindow(swapchainSrc, "private String facet$presentDirect(FrameImageTarget target)", 16000);
        int consume = body.indexOf("long unconsumedAcquire = target.presentAcquireSemaphore();");
        int gate = body.indexOf("facet$borrowPresentUntouched(true, unconsumedAcquire, borrowedWritten)");
        assertTrue(body.contains("FACET_PRESENT_TOUCH_AUDIT"), "presentDirect must emit the touch audit instrument");
        // #2516: the audit/identity lines are per-present instruments, so they must sit
        // inside the default-off probe gate, never print unconditionally every frame.
        int probeGate = body.indexOf("if (Discrim1494PresentProbe.enabled()) {");
        int audit = body.indexOf("FACET_PRESENT_TOUCH_AUDIT");
        int identity = body.indexOf("FACET_PRESENT_IDENTITY");
        int instr = body.indexOf("Discrim1494PresentProbe.logPresentInstr");
        assertTrue(probeGate >= 0 && audit > probeGate && identity > audit && instr > identity,
                "touch audit and identity lines must be gated by Discrim1494PresentProbe.enabled()");
        int retire = body.indexOf("abandonAcquiredImage(\"the frame never touched the borrowed swapchain image (#1494)\")");
        int transition = body.indexOf("preRecordedPresentTransitionBuffer(imageIndex, restingLayout)");
        int present = body.indexOf("presentEngine().present(borrowed, renderFinished)");
        assertTrue(consume >= 0 && gate > consume && retire > gate && transition > retire && present > retire,
                "facet$presentDirect must gate an untouched borrow (retire, no present) after reading "
                        + "the acquire semaphore and before recording the transition or presenting");
    }

    @Test
    void borrowMaterializeDecisionTableRequiresAllPreconditions() {
        int transferSrc = SwapchainCreateArguments.USAGE_TRANSFER_SRC;
        assertTrue(GllessFrameTarget.facet$canMaterializeBorrowToOwned(
                true, transferSrc, 1L, 2L, 3L, true, false, 1920, 1080),
                "all preconditions satisfied -> materialize");
        assertFalse(GllessFrameTarget.facet$canMaterializeBorrowToOwned(
                false, transferSrc, 1L, 2L, 3L, true, false, 1920, 1080),
                "no live borrow -> do not materialize");
        assertFalse(GllessFrameTarget.facet$canMaterializeBorrowToOwned(
                true, 0, 1L, 2L, 3L, true, false, 1920, 1080),
                "swapchain lacks TRANSFER_SRC -> cannot blit from borrowed image");
        assertFalse(GllessFrameTarget.facet$canMaterializeBorrowToOwned(
                true, transferSrc, 0L, 2L, 3L, true, false, 1920, 1080),
                "null borrowed image -> cannot materialize");
        assertFalse(GllessFrameTarget.facet$canMaterializeBorrowToOwned(
                true, transferSrc, 1L, 0L, 3L, true, false, 1920, 1080),
                "null owned image -> cannot materialize");
        assertFalse(GllessFrameTarget.facet$canMaterializeBorrowToOwned(
                true, transferSrc, 1L, 2L, 0L, true, false, 1920, 1080),
                "null owned view -> cannot materialize");
        assertFalse(GllessFrameTarget.facet$canMaterializeBorrowToOwned(
                true, transferSrc, 1L, 2L, 3L, false, false, 1920, 1080),
                "command buffer not recording -> cannot record inline blit");
        assertFalse(GllessFrameTarget.facet$canMaterializeBorrowToOwned(
                true, transferSrc, 1L, 2L, 3L, true, true, 1920, 1080),
                "inside render pass -> cannot record vkCmdBlitImage");
        assertFalse(GllessFrameTarget.facet$canMaterializeBorrowToOwned(
                true, transferSrc, 1L, 2L, 3L, true, false, 0, 1080),
                "zero width -> cannot materialize");
        assertFalse(GllessFrameTarget.facet$canMaterializeBorrowToOwned(
                true, transferSrc, 1L, 2L, 3L, true, false, 1920, 0),
                "zero height -> cannot materialize");
    }

    @Test
    void borrowMaterializeOffsetsVerticallyFlipDisplayOrderToGlOrder() {
        assertArrayEquals(new int[] {0, 1080, 1920, 0},
                GllessFrameTarget.facet$borrowMaterializeSourceOffsets(1920, 1080),
                "source offsets flip Y to invert present display order back into GL order");
        assertArrayEquals(new int[] {0, 0, 1920, 1080},
                GllessFrameTarget.facet$borrowMaterializeDestOffsets(1920, 1080),
                "destination offsets cover full owned colour image");
    }

    @Test
    void publishRouteMaterializesLiveBorrowAndPresentSwapchainRecognizesOwnedFrameImage() throws IOException {
        String recorderSrc = readRepoFile(
                "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java");
        int branch = recorderSrc.indexOf("if (\"frame-image\".equals(route)) {");
        int branchEnd = recorderSrc.indexOf("image = this.frameTarget.colorImage();", branch);
        assertTrue(branch >= 0 && branchEnd > branch);
        String body = recorderSrc.substring(branch, branchEnd);
        int matCall = body.indexOf("gllessTarget.materializeBorrowedColorToOwned(this.frame.commandBuffer)");
        int refusal = body.indexOf("reason=borrow-live");
        assertTrue(matCall >= 0 && refusal > matCall,
                "live borrow branch must attempt materializeBorrowedColorToOwned before falling back to borrow-live refusal");

        String targetSrc = readRepoFile("facet-vulkan/src/main/java/org/soutalab/facet/vulkan/GllessFrameTarget.java");
        String matBody = methodWindow(targetSrc,
                "public boolean materializeBorrowedColorToOwned(VkCommandBuffer command)", 9500);
        assertTrue(matBody.contains("DirectGlFrameBridge.closeConverterRendering(command);"),
                "materializeBorrowedColorToOwned must close held Lane 3 rendering before barriers/blit");
        assertTrue(matBody.contains("this.ownedColorImageLayout = VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL;"),
                "materializeBorrowedColorToOwned must update ownedColorImageLayout so releasePresentBorrow restores the true layout");
        assertTrue(matBody.contains("VulkanGlTexture.noteExternalForeignLayout(command, ownedImage, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);"),
                "materializeBorrowedColorToOwned must sync VulkanForeignLayoutLedger for the owned image");

        String presentSrc = readRepoFile(
                "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/PresentSwapchain.java");
        String publishBody = methodWindow(presentSrc,
                "void facet$publishFrameTexture(int glTextureName, long image, long view, int width, int height)",
                1800);
        assertTrue(publishBody.contains("gft.facet$ownedColorImage()"),
                "facet$publishFrameTexture must classify the owned colour image as frameImage even while a borrow is live");
    }

    @Test
    void walkOwnedUnderLiveBorrowPredicateDecisionTable() {
        assertTrue(PresentSwapchain.facet$walkSamplesOwnedUnderLiveBorrow(7L, 7L, true),
                "published name over the owned image with a live borrow -> guard applies");
        assertFalse(PresentSwapchain.facet$walkSamplesOwnedUnderLiveBorrow(7L, 7L, false),
                "no live borrow -> owned image holds real draws, no guard");
        assertFalse(PresentSwapchain.facet$walkSamplesOwnedUnderLiveBorrow(9L, 7L, true),
                "published name over a different image -> no guard");
        assertFalse(PresentSwapchain.facet$walkSamplesOwnedUnderLiveBorrow(0L, 7L, true),
                "no published image -> no guard");
        assertFalse(PresentSwapchain.facet$walkSamplesOwnedUnderLiveBorrow(7L, 0L, true),
                "no owned image -> no guard");
    }

    // Source-shape check (allowed per AGENTS.md: the route itself is the contract - the
    // sampling walk must attempt the materialize before its sampling transition and must
    // skip the transition when materialization is unavailable, mirroring the publish route).
    @Test
    void samplingWalkMaterializesOwnedUnderLiveBorrowBeforeTransition() throws IOException {
        String presentSrc = readRepoFile(
                "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/PresentSwapchain.java");
        String walkBody = methodWindow(presentSrc,
                "void facet$transitionPublishedFrameTextures(boolean general, long attachColor, long attachDepth,",
                18500);
        int guard = walkBody.indexOf("facet$walkSamplesOwnedUnderLiveBorrow(publishedImageHandleValue,");
        int materialize = walkBody.indexOf("walkTarget.materializeBorrowedColorToOwned(frame.commandBuffer)");
        int latch = walkBody.indexOf("funnel.mainColorSampledBorrowClosedFrame = frame.frameId;");
        int transition = walkBody.indexOf("entryValue.ensureSampledLayout(frame.commandBuffer);");
        assertTrue(guard >= 0 && materialize > guard && latch > materialize && transition > latch,
                "sampling walk must guard owned-under-borrow, attempt materialize, latch on failure, "
                        + "and only then record the sampling transition");
    }

    // Windows checkouts use CRLF (only *.md is pinned to LF in .gitattributes), which
    // breaks multi-line signature matches; normalize so the contract is OS-independent.
    private static String normalizeLineEndings(String source) {
        return source.replace("\r\n", "\n");
    }

    private static String methodWindow(String source, String signature, int length) {
        int start = source.indexOf(signature);
        assertTrue(start >= 0, "missing method signature: " + signature);
        return source.substring(start, Math.min(source.length(), start + length));
    }

    private static String readRepoFile(String repoRelative) throws IOException {
        Path direct = Paths.get(repoRelative);
        if (Files.exists(direct)) {
            return normalizeLineEndings(Files.readString(direct));
        }
        Path fromModule = Paths.get("..").resolve(repoRelative);
        if (Files.exists(fromModule)) {
            return normalizeLineEndings(Files.readString(fromModule));
        }
        throw new IllegalStateException("cannot locate " + repoRelative + " from " + Paths.get("").toAbsolutePath());
    }
}
