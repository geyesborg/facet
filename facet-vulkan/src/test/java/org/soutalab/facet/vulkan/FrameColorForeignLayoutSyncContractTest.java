package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.lwjgl.vulkan.VK10.VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL;
import static org.lwjgl.vulkan.VK10.VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL;
import static org.lwjgl.vulkan.VK10.VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL;
import static org.lwjgl.vulkan.VK10.VK_IMAGE_LAYOUT_UNDEFINED;

/**
 * Bidirectional layout synchronization between {@link GllessFrameTarget}'s frame colour image and
 * {@link VulkanGlTexture}'s foreign-layout ledger (#1560 / q-facet-v040-1874).
 * <p>
 * When the main frame colour image is published as a foreign {@link VulkanGlTexture} (for example,
 * GregTech bloom sampling the game framebuffer texture), two halves must stay in step:
 * <ol>
 *   <li><b>Owner -> ledger</b>: whenever {@link GllessFrameTarget} transitions {@code colorImage()}
 *   into {@code COLOR_RENDER_LAYOUT} (acquire, clear hand-back, sampling bootstrap) or
 *   {@link PresentSwapchain} restores it via a pre-recorded composed present, the foreign ledger
 *   must see {@code COLOR_RENDER_LAYOUT}. Without this, {@code FOREIGN_STATES} stays stuck at
 *   {@code SHADER_READ_ONLY_OPTIMAL}, {@code VulkanDirectGlSink.prepareExternalSamplers} gets
 *   {@code -1} from {@code foreignTransitionFrom} and skips the barrier, triggering
 *   {@code VUID-vkCmdDrawIndexed-imageLayout-00344}.</li>
 *   <li><b>Published walk -> owner</b>: whenever {@code PresentSwapchain.facet$transitionPublishedFrameTextures}
 *   transitions the published frame colour image to {@code SHADER_READ_ONLY_OPTIMAL}, it must update
 *   {@code GllessFrameTarget.noteColorImageLayout}, and discharging a deferred release must not
 *   clobber that non-render layout back to {@code COLOR_RENDER_LAYOUT} without a layout barrier.
 *   Without this, the next main-target acquire takes the self-transition memory-barrier fast path
 *   and leaves the image in {@code SHADER_READ_ONLY_OPTIMAL}, triggering
 *   {@code VUID-vkCmdBeginRendering-pRenderingInfo-09592} and {@code VUID-vkCmdDraw-None-09600}.</li>
 * </ol>
 * The first four tests execute the production {@link GllessFrameTarget} and {@link VulkanGlTexture}
 * methods directly without a GPU; the final structural wiring pins cover the device-bound barrier
 * call sites that have no device-free seat, per AGENTS.md.
 */
class FrameColorForeignLayoutSyncContractTest {

    private static final String MAIN = "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/";

    @Test
    void ownerColorLayoutNoteSyncsForeignLedgerWithinRecordingAndCommitsAtAcceptance() throws Exception {
        long cmd = 0x187401L;
        long image = 0x18740001L;
        GllessFrameTarget target = allocateTargetWithColorImage(image, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);
        VulkanGlTexture.declareForeignImage(image, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);

        VulkanGlTexture.beginLayoutRecording(cmd, "test frame acquire");
        target.facet$noteColorImageLayout(cmd, GllessFrameTarget.COLOR_RENDER_LAYOUT);

        assertEquals(GllessFrameTarget.COLOR_RENDER_LAYOUT, target.colorImageLayout(),
                "owner tracks COLOR_RENDER_LAYOUT after acquire");
        assertEquals(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL, VulkanGlTexture.recordingLayoutOf(cmd, image),
                "recording ledger sees COLOR_ATTACHMENT_OPTIMAL immediately within the same command buffer");
        assertEquals(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL,
                VulkanGlTexture.foreignTransitionFrom(cmd, image, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL),
                "prepareExternalSamplers must see COLOR_ATTACHMENT_OPTIMAL -> SHADER_READ_ONLY_OPTIMAL "
                        + "instead of -1 (VUID-vkCmdDrawIndexed-imageLayout-00344)");
        assertEquals(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL, VulkanGlTexture.foreignLayoutOf(image),
                "confirmed foreign layout must not advance before queue acceptance (N05)");

        VulkanGlTexture.commitLayoutRecording(cmd);
        assertEquals(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL, VulkanGlTexture.foreignLayoutOf(image),
                "confirmed foreign layout advances to COLOR_ATTACHMENT_OPTIMAL on commit");
    }

    @Test
    void abandonedOwnerColorLayoutRecordingLeavesConfirmedForeignLayoutUnchanged() throws Exception {
        long cmd = 0x187402L;
        long image = 0x18740002L;
        GllessFrameTarget target = allocateTargetWithColorImage(image, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);
        VulkanGlTexture.declareForeignImage(image, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);

        VulkanGlTexture.beginLayoutRecording(cmd, "test aborted frame acquire");
        target.facet$noteColorImageLayout(cmd, GllessFrameTarget.COLOR_RENDER_LAYOUT);
        assertEquals(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL, VulkanGlTexture.recordingLayoutOf(cmd, image));

        VulkanGlTexture.abandonLayoutRecording(cmd, "injected abort");
        assertEquals(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL, VulkanGlTexture.foreignLayoutOf(image),
                "abandoned recording must not advance the confirmed foreign layout");
    }

    @Test
    void confirmedExternalLayoutUpdatesLedgerForPreRecordedPresentReturn() {
        long nextCmd = 0x187403L;
        long image = 0x18740003L;
        VulkanGlTexture.declareForeignImage(image, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);

        // Before the composed-present notification, the next frame's sampler sees -1 (stale skip).
        assertEquals(-1,
                VulkanGlTexture.foreignTransitionFrom(nextCmd, image, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL));

        VulkanGlTexture.noteExternalConfirmedForeignLayout(image, GllessFrameTarget.COLOR_RENDER_LAYOUT);

        assertEquals(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL, VulkanGlTexture.foreignLayoutOf(image),
                "pre-recorded present return updates the confirmed foreign layout");
        assertEquals(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL,
                VulkanGlTexture.foreignTransitionFrom(nextCmd, image, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL),
                "next frame's prepareExternalSamplers must record a transition from COLOR_ATTACHMENT_OPTIMAL");

        // Unregistered handle is a safe no-op.
        VulkanGlTexture.noteExternalConfirmedForeignLayout(0x18749999L, GllessFrameTarget.COLOR_RENDER_LAYOUT);
        assertEquals(VK_IMAGE_LAYOUT_UNDEFINED, VulkanGlTexture.foreignLayoutOf(0x18749999L));
    }

    @Test
    void sampledFrameColorLayoutPreventsDeferredReleaseAbsorption() throws Exception {
        long image = 0x18740004L;
        GllessFrameTarget target = allocateTargetWithColorImage(image, GllessFrameTarget.COLOR_RENDER_LAYOUT);
        setField(target, "firstAcquire", false);
        setField(target, "depthImageLayout", GllessFrameTarget.DEPTH_RENDER_LAYOUT);
        target.deferReleaseBarriers(true);

        assertTrue(target.canAbsorbDeferredReleaseIntoAcquire(true),
                "steady-state COLOR_RENDER_LAYOUT can absorb deferred release");

        // Published-texture sampling pass moved the frame colour image to SHADER_READ_ONLY_OPTIMAL.
        target.noteColorImageLayout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);
        assertFalse(target.canAbsorbDeferredReleaseIntoAcquire(true),
                "SHADER_READ_ONLY_OPTIMAL must prevent deferred-release absorption so acquire records "
                        + "the layout barrier back to COLOR_RENDER_LAYOUT (VUID-09592/09600)");
    }

    @Test
    void deviceBoundColorTransitionSitesWireForeignLedgerSync() throws IOException {
        String targetSource = Files.readString(findRepoFile(MAIN + "GllessFrameTarget.java")).replace("\r\n", "\n");

        String acquire = methodSlice(targetSource,
                "public void recordAcquireBarriers(VkCommandBuffer commandBuffer, boolean frameImageAttached) {", 3000);
        assertTrue(acquire.contains("noteColorImageLayout(commandBuffer, COLOR_RENDER_LAYOUT);"),
                "recordAcquireBarriers must sync COLOR_RENDER_LAYOUT to the foreign ledger");

        String release = methodSlice(targetSource,
                "public void recordReleaseBarriers(VkCommandBuffer commandBuffer, boolean frameImageAttached) {", 2000);
        assertTrue(release.contains("if (this.colorImageLayout == COLOR_RENDER_LAYOUT)"),
                "recordReleaseBarriers must not clobber a non-render colorImageLayout");
        assertTrue(release.contains("noteColorImageLayout(commandBuffer, COLOR_RENDER_LAYOUT);"),
                "recordReleaseBarriers must sync COLOR_RENDER_LAYOUT when already in render layout");

        String toTransfer = methodSlice(targetSource,
                "private void recordGameClearsToTransfer(VkCommandBuffer command, boolean color, boolean depth) {", 3000);
        assertTrue(toTransfer.contains("VulkanGlTexture.noteExternalForeignLayout(command, colorImage(), DEPTH_TRANSFER_LAYOUT);"),
                "recordGameClearsToTransfer must note DEPTH_TRANSFER_LAYOUT for colorImage()");

        String clearToAttach = methodSlice(targetSource,
                "private void recordClearToAttachment(VkCommandBuffer command, boolean color, boolean depth) {", 3000);
        assertTrue(clearToAttach.contains("VulkanGlTexture.noteExternalForeignLayout(command, colorImage(), COLOR_RENDER_LAYOUT);"),
                "recordClearToAttachment must note COLOR_RENDER_LAYOUT for colorImage()");

        String bootstrap = methodSlice(targetSource,
                "public void initializeFrameImageForSampling() {", 3500);
        assertTrue(bootstrap.contains("noteColorImageLayout(command, DEPTH_TRANSFER_LAYOUT);"),
                "initializeFrameImageForSampling must note DEPTH_TRANSFER_LAYOUT");
        assertTrue(bootstrap.contains("noteColorImageLayout(command, COLOR_RENDER_LAYOUT);"),
                "initializeFrameImageForSampling must note COLOR_RENDER_LAYOUT");

        String presentSource = Files.readString(findRepoFile(MAIN + "PresentSwapchain.java")).replace("\r\n", "\n");
        assertTrue(presentSource.contains("VulkanGlTexture.noteExternalConfirmedForeignLayout(\n"
                        + "                            funnel.frameTarget.colorImage(), GllessFrameTarget.COLOR_RENDER_LAYOUT);"),
                "composed present must update the confirmed foreign layout after presentImage submits");

        // Window covers the whole walk method: the discrim1957 walk instrument (issue #1494)
        // is recorded inside it before the sampling transition, lengthening the method past
        // 10000 chars. The #1494 walk borrow guard lengthened it further, and the
        // discrim1494 borrow-branch instrument (PR #1910) moved the sampling-layout report
        // to offset 14429 (method now ends around offset ~18200). The discrim1494walk
        // non-borrow path instrument (q-facet-v040-2043) lengthened it further and moved
        // the report to offset 16765 (the next method starts at offset 21581). The window
        // still ends before the next method, so the assertions below cannot be satisfied
        // by a later method's code.
        String walk = methodSlice(presentSource,
                "void facet$transitionPublishedFrameTextures(boolean general, long attachColor, long attachDepth,", 19000);
        assertTrue(walk.contains("funnel.frameTarget.noteColorImageLayout(entryValue.samplingLayout());"),
                "sampling walk must report SHADER_READ_ONLY_OPTIMAL back to frameTarget");
        assertTrue(walk.contains("entryValue.ensureHandBackLayout(frame.commandBuffer, GllessFrameTarget.COLOR_RENDER_LAYOUT);"),
                "attach hand-back walk must return frame colour image to COLOR_RENDER_LAYOUT, not GENERAL");

        String coordSource = Files.readString(findRepoFile(MAIN + "FrameCoordinator.java")).replace("\r\n", "\n");
        assertTrue(coordSource.contains(
                "gllessTarget.noteColorImageLayout(this.commandBuffer,\n"
                        + "                            org.lwjgl.vulkan.KHRSwapchain.VK_IMAGE_LAYOUT_PRESENT_SRC_KHR);"),
                "direct-present fold must sync PRESENT_SRC_KHR through the command-bearing overload");
    }

    private static GllessFrameTarget allocateTargetWithColorImage(long image, int initialLayout) throws Exception {
        GllessFrameTarget target = TestInstances.allocate(GllessFrameTarget.class);
        setField(target, "colorImage", image);
        setField(target, "colorImageLayout", initialLayout);
        return target;
    }

    private static void setField(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private static String methodSlice(String source, String signature, int length) {
        int start = source.indexOf(signature);
        assertTrue(start >= 0, "cannot find " + signature);
        return source.substring(start, Math.min(source.length(), start + length));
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
