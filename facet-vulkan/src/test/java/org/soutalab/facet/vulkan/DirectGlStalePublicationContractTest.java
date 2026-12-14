package org.soutalab.facet.vulkan;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * The stale-publication rule of {@link VulkanDirectGlSink#resolveSamplers}
 * (#1560, GTCEu Unreal Bloom recurrence): a framebuffer colour name published
 * once over the frame target's owned image stays live and external while later
 * frames draw the world into a borrowed direct-present image, so the name must
 * be re-published before it is sampled - otherwise the composite reads the
 * owned image nothing draws into (black) and overwrites the world with it.
 * <p>
 * The behavioural half needs a live device and belongs to the confirmation
 * leg; this test executes the device-free pure extraction the gate is built
 * from and judges by its return values.
 */
class DirectGlStalePublicationContractTest {

    private static final long OWNED_FRAME_IMAGE = 0x280000000028L;
    private static final long BORROWED_PRESENT_IMAGE = 0x3bd00000003bdL;

    @Test
    void startupPublicationIsStaleOnceFramesBorrowThePresentImage() {
        assertTrue(VulkanDirectGlSink.facet$staleFramebufferPublication(
                OWNED_FRAME_IMAGE, BORROWED_PRESENT_IMAGE, false));
    }

    @Test
    void publicationNamingTheLiveMainImageIsNotStale() {
        assertFalse(VulkanDirectGlSink.facet$staleFramebufferPublication(
                OWNED_FRAME_IMAGE, OWNED_FRAME_IMAGE, false));
    }

    @Test
    void drawTargetsOwnAttachmentIsFeedbackNotStaleness() {
        assertTrue(VulkanDirectGlSink.facet$staleFramebufferPublication(
                OWNED_FRAME_IMAGE, BORROWED_PRESENT_IMAGE, false));
        assertFalse(VulkanDirectGlSink.facet$staleFramebufferPublication(
                OWNED_FRAME_IMAGE, BORROWED_PRESENT_IMAGE, true));
    }

    @Test
    void absentImagesAreNotStale() {
        assertFalse(VulkanDirectGlSink.facet$staleFramebufferPublication(
                0L, BORROWED_PRESENT_IMAGE, false));
        assertFalse(VulkanDirectGlSink.facet$staleFramebufferPublication(
                OWNED_FRAME_IMAGE, 0L, false));
    }
}
