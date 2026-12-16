package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.lwjgl.vulkan.VK10.VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL;
import static org.lwjgl.vulkan.VK10.VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL;
import static org.lwjgl.vulkan.VK10.VK_IMAGE_LAYOUT_UNDEFINED;

/**
 * Regression contracts for the #1494 residual VUID-VkImageMemoryBarrier-oldLayout-01197
 * (q-facet-v040-2002, seat record facet-01197seat-1216).
 * <p>
 * The frame target's owned colour image is tracked in two records: the foreign-layout ledger's
 * confirmed fact, written by the present path, and {@link GllessFrameTarget}'s own fields, which
 * receive the owned image's moves only as per-command-buffer pending notes. Once presents borrow
 * the swapchain image, no confirmed note runs for the owned image again, so one lost pending note
 * leaves confirmed at {@code COLOR_ATTACHMENT_OPTIMAL} over an image resting in
 * {@code SHADER_READ_ONLY_OPTIMAL}, and the published-name walk's first sampling barrier declares
 * the stale layout (one 01197 per run, immediately after pause open, in the 1995 recipe).
 * <p>
 * The fix drives the frame-owned name's walk transition from the owner's record: the walk calls
 * {@link VulkanGlTexture#syncForeignConfirmedFromOwner(long, int)} with the owner's layout before
 * {@code ensureSampledLayout}. The first tests execute that production ledger path device-free;
 * the last pin is a source-shape check, allowed per AGENTS.md because the walk's wiring itself is
 * the contract (the walk is device-bound and has no device-free seat).
 */
class OwnedFrameLayoutWalkSyncContractTest {

    @Test
    void staleConfirmedReconcilesToOwnerLayoutSoWalkDeclaresTrueOldLayout() {
        long image = 0x11970001L;
        long cmd = 0x119701L;
        VulkanGlTexture.declareForeignImage(image, VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL);

        // The pre-fix state: the walk would declare COLOR_ATTACHMENT_OPTIMAL as oldLayout for a
        // sampling transition, although the image actually rests in SHADER_READ_ONLY_OPTIMAL.
        assertEquals(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL,
                VulkanGlTexture.foreignTransitionFrom(cmd, image, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL));

        boolean changed = VulkanGlTexture.syncForeignConfirmedFromOwner(
                image, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);

        assertTrue(changed, "sync must report the reconciliation");
        assertEquals(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL, VulkanGlTexture.foreignLayoutOf(image),
                "confirmed now follows the owner's record for the owned frame image");
        assertEquals(-1, VulkanGlTexture.foreignTransitionFrom(cmd, image,
                        VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL),
                "the walk's sampling transition is now a skip, not a barrier with a stale oldLayout");
        assertEquals(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL,
                VulkanGlTexture.foreignTransitionFrom(cmd, image, VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL),
                "a later hand-back barrier declares the true SHADER_READ_ONLY_OPTIMAL as oldLayout");
    }

    @Test
    void syncIsNoOpWhenConfirmedAlreadyAgreesOrOwnerHasNoFact() {
        long image = 0x11970002L;
        VulkanGlTexture.declareForeignImage(image, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);

        assertFalse(VulkanGlTexture.syncForeignConfirmedFromOwner(
                        image, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL),
                "an agreeing owner record changes nothing");
        assertFalse(VulkanGlTexture.syncForeignConfirmedFromOwner(
                        image, VK_IMAGE_LAYOUT_UNDEFINED),
                "an UNDEFINED owner record must not clobber the confirmed fact");
        assertEquals(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL, VulkanGlTexture.foreignLayoutOf(image));
        assertFalse(VulkanGlTexture.syncForeignConfirmedFromOwner(
                        0x11979999L, VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL),
                "an image with no published wrapper is a safe no-op");
        assertEquals(VK_IMAGE_LAYOUT_UNDEFINED, VulkanGlTexture.foreignLayoutOf(0x11979999L));
    }

    @Test
    void walkDrivesFrameOwnedNameFromOwnerRecordBeforeSamplingTransition() throws IOException {
        String presentSource = Files.readString(findRepoFile(
                "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/PresentSwapchain.java"))
                .replace("\r\n", "\n");
        String walk = methodSlice(presentSource,
                "void facet$transitionPublishedFrameTextures(boolean general, long attachColor, long attachDepth,\n"
                        + "            long[] attachImages) {",
                20000);
        int sync = walk.indexOf("VulkanGlTexture.syncForeignConfirmedFromOwner(");
        int sampled = walk.indexOf("entryValue.ensureSampledLayout(frame.commandBuffer);");
        assertTrue(sync >= 0, "the walk must reconcile the owned image's confirmed layout from the owner record");
        assertTrue(sampled > sync,
                "the reconciliation must precede the sampling transition whose oldLayout it decides");
        assertTrue(walk.contains("Discrim1957Probe.logOwnedDivergence("),
                "the walk must run the FACET_OWNED_LAYOUT_DIVERGENCE discriminating instrument");
        assertTrue(walk.contains("discrimTarget.facet$ownedColorImageLayout()"),
                "while a borrow is live the owner record is the saved owned layout");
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
