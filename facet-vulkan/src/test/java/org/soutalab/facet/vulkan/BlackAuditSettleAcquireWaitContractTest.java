package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.lwjgl.vulkan.VK10.VK_NULL_HANDLE;

/**
 * Contract for the #1494 black-audit settle ordering fix (leg q-facet-v040-2133b): the settle
 * re-read of a just-re-acquired swapchain image must stay inside the acquire synchronization.
 * The measured failure was one UNASSIGNED-non-acquired-swapchain-image-used error on the audited
 * image, fired by the settle readback's bare one-shot submission in the line immediately before
 * the REREAD verdict: the submission transitioned the image without waiting its acquire
 * semaphore. The pure wait/consumption decisions are executed directly here; the device-bound
 * wiring (the readback submission carrying the wait, the consume-on-read hand-out at the borrow
 * settle, the composed caller's dropped duplicate wait) is pinned by source shape, the
 * established form for device-bound guards in this suite (see {@code LandedFixGuardContractTest}).
 */
class BlackAuditSettleAcquireWaitContractTest {

    private static final String SWAPCHAIN =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanSwapchain.java";
    private static final String CONTEXT =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanContext.java";
    private static final String PRESENT =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/PresentSwapchain.java";

    private static String read(String path) throws IOException {
        // Windows checkouts hand the file back with CRLF endings; the pins are written against LF.
        return new String(Files.readAllBytes(findRepoFile(path)), StandardCharsets.UTF_8)
                .replace("\r\n", "\n");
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

    private static String window(String source, String marker, int length) {
        int start = source.indexOf(marker);
        assertTrue(start >= 0, "marker present: " + marker);
        return source.substring(start, Math.min(source.length(), start + length));
    }

    @Test
    void aFiringSettleWaitsTheOfferedAcquireSemaphore() {
        assertEquals(0x2AL, VulkanSwapchain.blackAuditSettleWaitSemaphore(true, 0x2AL));
    }

    @Test
    void aSettleThatDoesNotFireWaitsNothing() {
        assertEquals(VK_NULL_HANDLE, VulkanSwapchain.blackAuditSettleWaitSemaphore(false, 0x2AL));
    }

    @Test
    void aSettleWithNoAcquireOfferedWaitsNothing() {
        assertEquals(VK_NULL_HANDLE, VulkanSwapchain.blackAuditSettleWaitSemaphore(true, VK_NULL_HANDLE));
    }

    @Test
    void consumptionRequiresAFiredSettleAnOfferedSemaphoreAndASubmittedReadback() {
        assertTrue(VulkanSwapchain.blackAuditSettleConsumesAcquire(true, 0x2AL, true));
        assertFalse(VulkanSwapchain.blackAuditSettleConsumesAcquire(false, 0x2AL, true));
        assertFalse(VulkanSwapchain.blackAuditSettleConsumesAcquire(true, VK_NULL_HANDLE, true));
        // A readback that never reached the queue waited nothing: the caller keeps its wait.
        assertFalse(VulkanSwapchain.blackAuditSettleConsumesAcquire(true, 0x2AL, false));
    }

    @Test
    void theSettleReadbackSubmissionCarriesTheAcquireWait() throws IOException {
        String body = window(read(SWAPCHAIN), "private static int[] readBackBlock(VulkanContext context,"
                + " long image, int format, int width, int height, int x, int y,\n"
                + "            int blockWidth, int blockHeight, long waitSemaphore", 20000);
        assertTrue(body.contains("context.endCommands(commands, waitSemaphore,"),
                "the waiting readback form must submit through the semaphore-waiting endCommands");
        assertTrue(body.contains("VK_PIPELINE_STAGE_TRANSFER_BIT"
                        + " | VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT"),
                "the wait stage must cover the stages the copy's barrier transitions at");
    }

    @Test
    void theOneShotSubmitCanWaitASemaphore() throws IOException {
        String body = window(read(CONTEXT),
                "public void endCommands(VkCommandBuffer commandBuffer, long waitSemaphore,"
                        + " int waitDstStageMask)", 6000);
        assertTrue(body.contains("submit.waitSemaphoreCount(1)"),
                "the waiting endCommands form must put the semaphore on the submission");
        assertTrue(body.contains(".pWaitSemaphores(stack.longs(waitSemaphore))"),
                "the waiting endCommands form must pass the semaphore handle through");
    }

    @Test
    void theBorrowSettleHandsThePendingAcquireWaitToTheSettle() throws IOException {
        String body = window(read(PRESENT), "facet$settleBlackAuditsOnAcquire(target.borrowedPresentImage().image(),",
                400);
        assertTrue(body.contains("target, org.lwjgl.vulkan.VK10.VK_NULL_HANDLE, null"),
                "the direct borrow settle must pass the frame target so its pending acquire wait"
                        + " is consumed by the settle readback");
    }

    @Test
    void theComposedSettleReportsConsumptionAndLaterWaitsDropIt() throws IOException {
        String source = read(SWAPCHAIN);
        String settleCall = window(source,
                "boolean[] settleConsumedAcquire = this.settleConsumedAcquireScratch;", 1200);
        assertTrue(settleCall.contains("settleConsumedAcquire[0] = false;"),
                "the reused scratch must be reset before the settle call");
        assertTrue(settleCall.contains("null, acquire, settleConsumedAcquire"),
                "the composed settle must offer its own acquire semaphore and learn of consumption");
        assertTrue(source.contains("this.presentWaitSemaphores[0] = settleConsumedAcquire[0]"
                        + " ? VK_NULL_HANDLE : acquire;"),
                "the composed blit submission must not wait an acquire the settle already waited");
        assertTrue(source.contains("&& !settleConsumedAcquire[0]"),
                "the async composed present must not take the acquire when the settle consumed it");
        assertTrue(source.contains("if (!settleConsumedAcquire[0]) {\n"
                        + "                    bare.pWaitSemaphores(stack.longs(acquire));"),
                "the bare present must not wait an acquire the settle already waited");
    }

    @Test
    void theComposedPresentReusesAndResetsOneScratchAcrossPresents() throws IOException {
        String source = read(SWAPCHAIN);
        assertTrue(source.contains("private final boolean[] settleConsumedAcquireScratch = new boolean[1];"),
                "the acquire-consumption scratch must be a reused field, not allocated per present");
        int start = source.indexOf("private String facet$presentImage(");
        int end = source.indexOf("/** L8 (PERF-SCOUT6 F-3)", start);
        assertTrue(start >= 0 && end > start, "facet$presentImage must be present between its markers");
        String body = source.substring(start, end);
        int acquire = body.indexOf(
                "boolean[] settleConsumedAcquire = this.settleConsumedAcquireScratch;");
        int reset = body.indexOf("settleConsumedAcquire[0] = false;", acquire);
        int settle = body.indexOf("facet$settleBlackAuditsOnAcquire(image, index.get(0),", acquire);
        assertTrue(acquire >= 0 && reset > acquire && settle > reset,
                "every present must reset the reused scratch before handing it to the settle");
        assertFalse(body.contains("new boolean[1]"),
                "facet$presentImage must not allocate a boolean array per present");
    }

    @Test
    void anUnsubmittedBorrowReadbackRestoresThePendingAcquireWait() throws IOException {
        String body = window(read(SWAPCHAIN),
                "void facet$settleBlackAuditsOnAcquire(long acquiredImage, int acquiredIndex,"
                        + " int acquiredInitialLayout,\n"
                        + "            GllessFrameTarget borrowTarget", 9000);
        assertTrue(body.contains("borrowTarget.facet$restorePresentAcquireWait()"),
                "a settle readback that never reached the queue must hand the acquire wait back");
        assertTrue(body.contains("borrowTarget.presentAcquireSemaphore()"),
                "the borrow's acquire wait is taken consume-on-read, only when a settle fires");
    }
}
