package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract for the #1494 black-frame audit in {@link VulkanSwapchain}: the pure pixel counting the
 * audit decision delegates to is executed directly here, and the device-bound wiring (audit line on
 * a pure-black sampled frame, deferred re-read of the same image on the next present) is pinned by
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
        String source = Files.readString(findRepoFile(SWAPCHAIN));
        assertTrue(source.contains("facet$isPureBlackFrame(pixels, pixels.length)"),
                "the first member must be judged through the pure helper when it is stored");
        assertTrue(source.contains("this.flickerBlackAuditPrevImage = image"),
                "a pure-black first member must register its image for the deferred re-read");
        assertTrue(source.contains("FACET_FLICKER_BLACK_AUDIT member=prev"),
                "the first member's audit line must be distinguishable from the second member's");
        assertTrue(source.contains("facet$settleBlackAudit(auditImage, auditFrame, \"prev\", image)"),
                "the pending first-member audit must be settled on the next present");
        assertTrue(source.contains("\" member=\" + member"),
                "the re-read lines must carry the member tag so stillBlack is attributable");
    }
}
