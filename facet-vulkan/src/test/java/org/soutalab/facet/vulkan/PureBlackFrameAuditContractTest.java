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

/**
 * Contract for the #1494 black-frame audit in {@link VulkanSwapchain}: the pure pixel counting the
 * audit decision delegates to is executed directly here, and the device-bound wiring (audit line on
 * a pure-black sampled frame, deferred re-read of the same image on its re-acquire) is pinned by
 * source shape, the established form for device-bound guards in this suite (see
 * {@code LandedFixGuardContractTest}).
 */
class PureBlackFrameAuditContractTest {

    private static final String SWAPCHAIN =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanSwapchain.java";

    @Test
    void countsOnlyPixelsWithAllColourChannelsZero() {
        int[] pixels = {0xFF000000, 0x00000000, 0xFF010000, 0xFF000100, 0xFF000001, 0x00000000};
        assertEquals(3L, VulkanSwapchain.facet$countPureBlackPixels(pixels, pixels.length));
    }

    @Test
    void alphaChannelDoesNotAffectBlackness() {
        int[] pixels = {0x00000000, 0x7F000000, 0xFF000000};
        assertTrue(VulkanSwapchain.facet$isPureBlackFrame(pixels, pixels.length));
    }

    @Test
    void oneNonBlackPixelDefeatsTheVerdict() {
        int[] pixels = {0xFF000000, 0xFF000000, 0xFF000002, 0xFF000000};
        assertFalse(VulkanSwapchain.facet$isPureBlackFrame(pixels, pixels.length));
    }

    @Test
    void countBoundIsRespectedAndEmptyIsNotBlack() {
        int[] pixels = {0xFF000000, 0xFFFFFFFF};
        assertTrue(VulkanSwapchain.facet$isPureBlackFrame(pixels, 1));
        assertFalse(VulkanSwapchain.facet$isPureBlackFrame(pixels, 0));
        assertFalse(VulkanSwapchain.facet$isPureBlackFrame(pixels, pixels.length));
    }

    @Test
    void blackAuditSettlesOnlyOnReacquireOfTheSameImageInPresentSrc() {
        int presentSrc = org.lwjgl.vulkan.KHRSwapchain.VK_IMAGE_LAYOUT_PRESENT_SRC_KHR;
        int undefined = org.lwjgl.vulkan.VK10.VK_IMAGE_LAYOUT_UNDEFINED;
        assertTrue(VulkanSwapchain.blackAuditSettlesOnAcquire(0xA0L, 1, 0xA0L, 1, presentSrc),
                "same handle, same index, back in PRESENT_SRC -> settle at this acquire");
        assertFalse(VulkanSwapchain.blackAuditSettlesOnAcquire(0xA0L, 1, 0xB0L, 1, presentSrc),
                "a different image at the same index (new generation) must not settle the audit");
        assertFalse(VulkanSwapchain.blackAuditSettlesOnAcquire(0xA0L, 1, 0xA0L, 2, presentSrc),
                "the same handle under a different index must not settle the audit");
        assertFalse(VulkanSwapchain.blackAuditSettlesOnAcquire(0xA0L, 1, 0xA0L, 1, undefined),
                "an image acquired for the first time (UNDEFINED) holds no presented content");
        assertFalse(VulkanSwapchain.blackAuditSettlesOnAcquire(0L, -1, 0xA0L, 1, presentSrc),
                "no pending audit -> nothing settles");
    }

    // Source-shape check (allowed per AGENTS.md: the wiring itself is the contract - the
    // re-read must never again run from the present diagnostics, where the audited image has
    // already been presented and is no longer acquired; it must run from the acquire seats).
    @Test
    void blackAuditRereadIsWiredToAcquireSeatsNotPresentDiagnostics() throws IOException {
        String src = new String(Files.readAllBytes(findRepoFile(SWAPCHAIN)), StandardCharsets.UTF_8);
        String diagnostics = src.substring(src.indexOf("private void facet$presentDiagnostics("),
                src.indexOf("private void facet$presentDiagnostics(") + 20000);
        assertFalse(diagnostics.contains("facet$settleBlackAudit("),
                "present diagnostics must not re-read a presented (non-acquired) swapchain image");
        assertTrue(src.contains("facet$settleBlackAuditsOnAcquire(image, index.get(0),"),
                "the composed present must settle the audit at its own acquire");
        String presentSwapchain = new String(Files.readAllBytes(findRepoFile(
                "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/PresentSwapchain.java")),
                StandardCharsets.UTF_8);
        assertTrue(presentSwapchain.contains("facet$settleBlackAuditsOnAcquire(target.borrowedPresentImage().image(),"),
                "the direct present's borrow seat must settle the audit right after the borrow");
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

    @Test
    void auditIsWiredIntoTheFlickerSampler() throws IOException {
        String source = Files.readString(findRepoFile(SWAPCHAIN));
        assertTrue(source.contains("FACET_FLICKER_BLACK_AUDIT"),
                "a pure-black sampled frame must emit the audit line naming its image");
        assertTrue(source.contains("FACET_FLICKER_BLACK_REREAD"),
                "the next present must re-read the audited image and report stillBlack");
        assertTrue(source.contains("facet$isPureBlackFrame(pixels, count)"),
                "the sampler must judge the frame through the pure helper this test executes");
    }

    @Test
    void auditAlsoCoversThePairsFirstMember() throws IOException {
        // The black frame of leg q-facet-v040-2119 sat on the pair's first member, which the
        // second-member-only audit could not see: the sampler must judge the first member through
        // the same pure helper when it is stored, register that member's image, and settle the
        // registration through the same deferred re-read on the next present.
        // Windows checkouts hand the file back with CRLF endings; the pins are written against LF.
        String source = Files.readString(findRepoFile(SWAPCHAIN)).replace("\r\n", "\n");
        assertTrue(source.contains("facet$isPureBlackFrame(pixels, pixels.length)"),
                "the first member must be judged through the pure helper when it is stored");
        assertTrue(source.contains("this.flickerBlackAuditPrevImage = image"),
                "a pure-black first member must register its image for the deferred re-read");
        assertTrue(source.contains("FACET_FLICKER_BLACK_AUDIT member=prev"),
                "the first member's audit line must be distinguishable from the second member's");
        assertTrue(source.contains("facet$settleBlackAudit(auditImage, auditFrame, \"prev\", auditPath, auditSource,\n"
                        + "                    blackAuditSettleWaitSemaphore(true, offered), submitted)"),
                "the pending first-member audit must be settled at that image's re-acquire");
        assertTrue(source.contains("\" member=\" + member"),
                "the re-read lines must carry the member tag so stillBlack is attributable");
    }

    @Test
    void unassignedNonAcquiredClassifierMatchesOnlyThatMessage() {
        assertTrue(ValidationSupport.facet$isUnassignedNonAcquired(
                "UNASSIGNED-non-acquired-swapchain-image-used", null));
        assertTrue(ValidationSupport.facet$isUnassignedNonAcquired(null,
                "the image was used with UNASSIGNED-non-acquired-swapchain-image-used"));
        assertFalse(ValidationSupport.facet$isUnassignedNonAcquired("VUID-01197", "some other error"));
        assertFalse(ValidationSupport.facet$isUnassignedNonAcquired(null, null));
        assertEquals(0L, ValidationSupport.facet$unassignedNonAcquiredCount(),
                "no messenger runs in a device-free test, so the count starts at zero");
    }

    @Test
    void auditRecordsPresentPathAndBlitSourceForTheSeparation() throws IOException {
        // q-facet-v040-2128 preregistered separation: the settle must name the audited frame's
        // present path, judge the composed path's blit source, and carry the UNASSIGNED count.
        String source = Files.readString(findRepoFile(SWAPCHAIN));
        assertTrue(source.contains("facet$presentDiagnostics(image, index.get(0), acquire, renderFinished, \"composed\", sourceImage)"),
                "the blit present must hand its path and blit source to the diagnostics");
        assertTrue(source.contains("facet$presentDiagnostics(image, imageIndex, VK_NULL_HANDLE, renderFinished, \"direct\", VK_NULL_HANDLE)"),
                "the direct present must hand its path (and no blit source) to the diagnostics");
        assertTrue(source.contains("this.flickerBlackAuditPath = presentPath"),
                "a pure-black second member must register its present path");
        assertTrue(source.contains("this.flickerBlackAuditPrevPath = presentPath"),
                "a pure-black first member must register its present path");
        assertTrue(source.contains("FACET_FLICKER_BLACK_SOURCE"),
                "a composed audit must emit the blit source verdict at settle");
        assertTrue(source.contains("sourceStillBlack="),
                "the source verdict must be a pure-black judgement through the shared helper's shape");
        assertTrue(source.contains("ValidationSupport.facet$unassignedNonAcquiredCount()"),
                "the settle line must carry the UNASSIGNED-non-acquired count");
        assertTrue(source.contains("unassignedNonAcquired="),
                "the settle line must name the UNASSIGNED-non-acquired count");
    }
}
