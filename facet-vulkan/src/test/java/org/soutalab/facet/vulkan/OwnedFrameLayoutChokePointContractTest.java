package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.lwjgl.vulkan.VK10.VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL;
import static org.lwjgl.vulkan.VK10.VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL;
import static org.lwjgl.vulkan.VK10.VK_IMAGE_LAYOUT_UNDEFINED;

/**
 * Regression contracts for the #1494 residual VUID-VkImageMemoryBarrier-oldLayout-01197 after
 * PR #1894 (facet-01197redesign-1217, evidence: facet-01197leg-1217 RESULT 2026-12-17).
 * <p>
 * PR #1894 reconciled the owned frame image's confirmed layout from the owner's record only in
 * the published-name walk's sampling-side branch. The 1995-recipe acceptance leg still recorded
 * exactly one 01197 per run at pause open, as the run's transition #1, from
 * {@code VulkanGlTexture.transitionForeignLayout} - the choke point every {@code ensure*Layout}
 * call on a foreign wrapper funnels through, including callers outside that walk branch
 * (Lane2ImmediateRecorder's published-chain-output sampling, VulkanDirectGlSink's external
 * sampler preparation and side-rendering hand-backs). The walk's divergence instrument could not
 * report it either: {@link Discrim1957Probe} only logs when the {@code discrim1957} probe token
 * is enabled, which the leg recipe does not set.
 * <p>
 * The redesign registers the owned image and a live owner-layout source with the ledger
 * ({@link VulkanForeignLayoutLedger#registerOwnedFrameImage}) and reconciles at the choke point
 * ({@link VulkanForeignLayoutLedger#reconcileOwnedFrameFromOwner}). The behavioural tests below
 * execute that production ledger path device-free and judge by return values and ledger state.
 * The last test is a source-shape pin, allowed per AGENTS.md because the wiring itself is the
 * contract: the choke point is device-bound and has no device-free seat, so only the shape can
 * pin that the reconcile runs before the oldLayout decision for every caller.
 */
class OwnedFrameLayoutChokePointContractTest {

    @Test
    void chokePointReconcileRepairsStaleConfirmedBeforeOldLayoutDecision() {
        long image = 0x11971101L;
        long cmd = 0x119711L;
        AtomicInteger ownerLayout = new AtomicInteger(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);
        VulkanGlTexture.declareForeignImage(image, VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL);
        VulkanForeignLayoutLedger.registerOwnedFrameImage(image, ownerLayout::get);
        try {
            // The pre-redesign state a non-walk caller met: the barrier would declare
            // COLOR_ATTACHMENT_OPTIMAL for an image resting in SHADER_READ_ONLY_OPTIMAL.
            assertEquals(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL,
                    VulkanGlTexture.foreignTransitionFrom(cmd, image, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL));

            boolean changed = VulkanGlTexture.reconcileOwnedFrameFromOwner(image);

            assertTrue(changed, "the choke-point reconcile must report the repair");
            assertEquals(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL, VulkanGlTexture.foreignLayoutOf(image),
                    "confirmed now follows the owner's record for the owned frame image");
            assertEquals(-1, VulkanGlTexture.foreignTransitionFrom(cmd, image,
                            VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL),
                    "a sampling transition is now a skip, not a barrier with a stale oldLayout");
            assertEquals(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL,
                    VulkanGlTexture.foreignTransitionFrom(cmd, image, VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL),
                    "a later hand-back barrier declares the true SHADER_READ_ONLY_OPTIMAL as oldLayout");
            assertFalse(VulkanGlTexture.reconcileOwnedFrameFromOwner(image),
                    "a second reconcile with agreeing records changes nothing");
        } finally {
            VulkanForeignLayoutLedger.clearOwnedFrameImage(image);
        }
    }

    @Test
    void reconcileIgnoresUnregisteredImagesAndOwnerWithoutFact() {
        long image = 0x11971102L;
        VulkanGlTexture.declareForeignImage(image, VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL);

        assertFalse(VulkanGlTexture.reconcileOwnedFrameFromOwner(image),
                "an image that is not the registered owned frame image is never reconciled");
        assertEquals(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL, VulkanGlTexture.foreignLayoutOf(image));

        VulkanForeignLayoutLedger.registerOwnedFrameImage(image, () -> VK_IMAGE_LAYOUT_UNDEFINED);
        try {
            assertFalse(VulkanGlTexture.reconcileOwnedFrameFromOwner(image),
                    "an UNDEFINED owner record must not clobber the confirmed fact");
            assertEquals(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL, VulkanGlTexture.foreignLayoutOf(image));
        } finally {
            VulkanForeignLayoutLedger.clearOwnedFrameImage(image);
        }
        assertEquals(0L, VulkanForeignLayoutLedger.registeredOwnedFrameImage(),
                "clearing the registration leaves no owned frame image behind");
        assertFalse(VulkanGlTexture.reconcileOwnedFrameFromOwner(image),
                "after the target is deleted the reconcile is a no-op again");
    }

    @Test
    void transitionRecordingReconcilesOwnedImageBeforeDecidingOldLayout() throws IOException {
        String textureSource = Files.readString(findRepoFile(
                "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanGlTexture.java"))
                .replace("\r\n", "\n");
        String transition = methodSlice(textureSource,
                "    private void transitionForeignLayout(VkCommandBuffer commandBuffer, int newLayout) {",
                4000);
        int reconcile = transition.indexOf("reconcileOwnedFrameFromOwner(this.foreignState.image);");
        int settled = transition.indexOf("facet$layoutSettled(this.foreignState, newLayout)");
        int decide = transition.indexOf("foreignTransitionFrom(address, this.foreignState.image, newLayout)");
        assertTrue(reconcile >= 0, "the choke point must reconcile the owned image from the owner record");
        assertTrue(settled > reconcile, "the reconcile must precede the settled fast path");
        assertTrue(decide > reconcile, "the reconcile must precede the oldLayout decision");

        String targetSource = Files.readString(findRepoFile(
                "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/GllessFrameTarget.java"))
                .replace("\r\n", "\n");
        assertTrue(targetSource.contains("VulkanForeignLayoutLedger.registerOwnedFrameImage(target.colorImage,"),
                "the frame target must register its owned colour image at creation");
        assertTrue(targetSource.contains("VulkanForeignLayoutLedger.clearOwnedFrameImage(this.colorImage);"),
                "the frame target must drop the registration when it is deleted");
    }

    private static String methodSlice(String source, String signature, int window) {
        int start = source.indexOf(signature);
        assertTrue(start >= 0, "signature not found: " + signature);
        return source.substring(start, Math.min(source.length(), start + window));
    }

    private static Path findRepoFile(String relative) {
        Path path = Paths.get(relative);
        if (Files.exists(path)) {
            return path;
        }
        Path parent = Paths.get("").toAbsolutePath();
        while (parent != null) {
            Path candidate = parent.resolve(relative);
            if (Files.exists(candidate)) {
                return candidate;
            }
            parent = parent.getParent();
        }
        return path;
    }
}
