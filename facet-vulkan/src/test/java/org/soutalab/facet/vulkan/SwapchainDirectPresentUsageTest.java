package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;
import org.lwjgl.vulkan.VK10;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pins the direct present path's swapchain usage contract (design section 2.5; lanechat #8830 (3)(4)):
 * <ul>
 *   <li>In the direct present mode (the explicit {@code transferOnlyPresent=false} overloads; the
 *       four-argument default stays the transfer-only shape of issue #422 (a), restored at the opt-in
 *       landing), {@link SwapchainCreateArguments#select} requires {@code COLOR_ATTACHMENT} - the frame
 *       renders straight into the swapchain image - and keeps the transfer bits the surface offers, for
 *       the present readback/dump block and the loading screen's standalone present: a transfer-only
 *       swapchain cannot be rendered into at all.</li>
 *   <li>{@link VulkanSwapchain#imageViewsWanted(int)} creates views exactly when colour-attachment usage
 *       is present - under the direct path that is always, so every generation carries the views the
 *       lender hands borrowers (and {@code VUID-VkImageViewCreateInfo-image-04441} stays satisfied for
 *       any transfer-only usage a future caller might still probe).</li>
 *   <li>{@link VulkanSwapchain#transferDstEntrySrcStage()} still chains the {@code UNDEFINED ->
 *       TRANSFER_DST} transition at {@code TRANSFER_BIT}: the clear-and-present probe and the image
 *       initialization path still enter swapchain images as transfer destinations.</li>
 * </ul>
 */
class SwapchainDirectPresentUsageTest {
    private static final int ALL_USAGE = SwapchainCreateArguments.USAGE_COLOR_ATTACHMENT
            | SwapchainCreateArguments.USAGE_TRANSFER_DST | SwapchainCreateArguments.USAGE_TRANSFER_SRC;

    private static SwapchainCreateArguments.Surface surfaceWithUsage(int usage) {
        SwapchainCreateArguments.Surface surface = new SwapchainCreateArguments.Surface();
        surface.minImageCount = 2;
        surface.maxImageCount = 0;
        surface.supportedUsage = usage;
        surface.supportedCompositeAlpha = SwapchainCreateArguments.ALPHA_OPAQUE;
        surface.formats = new int[] {SwapchainCreateArguments.FORMAT_B8G8R8A8_UNORM, 0};
        surface.currentExtentWidth = 1024;
        surface.currentExtentHeight = 640;
        return surface;
    }

    private static SwapchainCreateArguments.Surface surfaceWithFormats(int... formats) {
        SwapchainCreateArguments.Surface surface = surfaceWithUsage(ALL_USAGE);
        surface.formats = formats;
        return surface;
    }

    @Test
    void selectPrefersTheFrameFormatWhenDirectPresentAsks() {
        // Offered BGRA first, RGBA second: without the preference the surface order wins (44); with it,
        // the classic frame format (37) is chosen, so a surface offering both keeps the frame in the
        // format it has always used. A BGRA-only offer still takes 44 - since the BGRA ignition the
        // frame follows it there, so that generation is borrowable too.
        SwapchainCreateArguments.Surface surface = surfaceWithFormats(
                SwapchainCreateArguments.FORMAT_B8G8R8A8_UNORM, 0,
                SwapchainCreateArguments.FORMAT_R8G8B8A8_UNORM, 0);
        assertEquals(SwapchainCreateArguments.FORMAT_B8G8R8A8_UNORM,
                SwapchainCreateArguments.select(surface, 1024, 640, 3, false, false).format);
        assertEquals(SwapchainCreateArguments.FORMAT_R8G8B8A8_UNORM,
                SwapchainCreateArguments.select(surface, 1024, 640, 3, false, true).format);
    }

    @Test
    void selectFallsBackWithANoteWhenTheFrameFormatIsNotOffered() {
        SwapchainCreateArguments.Surface surface = surfaceWithFormats(
                SwapchainCreateArguments.FORMAT_B8G8R8A8_SRGB, 0,
                SwapchainCreateArguments.FORMAT_B8G8R8A8_UNORM, 0);
        SwapchainCreateArguments.Result result =
                SwapchainCreateArguments.select(surface, 1024, 640, 3, false, true);
        assertEquals(SwapchainCreateArguments.FORMAT_B8G8R8A8_UNORM, result.format);
        assertTrue(result.formatNote.contains("did not offer"),
                "the fallback must say the preferred format was not offered: " + result.formatNote);
    }

    @Test
    void selectKeepsColourAttachmentAndEveryOfferedTransferBit() {
        SwapchainCreateArguments.Result result =
                SwapchainCreateArguments.select(surfaceWithUsage(ALL_USAGE), 1024, 640, 3, false, false);
        assertNull(result.refusal);
        assertEquals(ALL_USAGE, result.usage);
        assertEquals("", result.droppedUsage);
        assertFalse(result.describe().contains("transfer-only"),
                "the reconciliation must not claim the deleted blit path's shape: " + result.describe());
    }

    @Test
    void selectRefusesASurfaceWithoutColourAttachment() {
        int noColour = SwapchainCreateArguments.USAGE_TRANSFER_DST
                | SwapchainCreateArguments.USAGE_TRANSFER_SRC;
        SwapchainCreateArguments.Result result =
                SwapchainCreateArguments.select(surfaceWithUsage(noColour), 1024, 640, 3, false, false);
        assertNotNull(result.refusal);
        assertTrue(result.refusal.contains("colour-attachment"), result.refusal);
    }

    @Test
    void selectAcceptsColourAttachmentOnlyAndNamesTheDroppedTransferBits() {
        SwapchainCreateArguments.Result result = SwapchainCreateArguments.select(
                surfaceWithUsage(SwapchainCreateArguments.USAGE_COLOR_ATTACHMENT), 1024, 640, 3, false, false);
        assertNull(result.refusal);
        assertEquals(SwapchainCreateArguments.USAGE_COLOR_ATTACHMENT, result.usage);
        assertTrue(result.droppedUsage.contains("TRANSFER_DST"), result.droppedUsage);
        assertTrue(result.droppedUsage.contains("TRANSFER_SRC"), result.droppedUsage);
    }

    @Test
    void selectKeepsOnlyTheTransferBitsTheSurfaceOffers() {
        int colourAndDst = SwapchainCreateArguments.USAGE_COLOR_ATTACHMENT
                | SwapchainCreateArguments.USAGE_TRANSFER_DST;
        SwapchainCreateArguments.Result result =
                SwapchainCreateArguments.select(surfaceWithUsage(colourAndDst), 1024, 640, 3, false, false);
        assertNull(result.refusal);
        assertEquals(colourAndDst, result.usage);
        assertTrue(result.droppedUsage.contains("TRANSFER_SRC"), result.droppedUsage);
        assertFalse(result.droppedUsage.contains("TRANSFER_DST"), result.droppedUsage);
    }

    @Test
    void selectIncludesSampledBitWhenOfferedForDirectPresent() {
        int withSampled = ALL_USAGE | SwapchainCreateArguments.USAGE_SAMPLED;
        SwapchainCreateArguments.Result direct =
                SwapchainCreateArguments.select(surfaceWithUsage(withSampled), 1024, 640, 3, false, false);
        assertNull(direct.refusal);
        assertEquals(withSampled, direct.usage,
                "direct present borrows swapchain images that VulkanOpaqueCopy samples via texelFetch");

        SwapchainCreateArguments.Result transferOnly =
                SwapchainCreateArguments.select(surfaceWithUsage(withSampled), 1024, 640, 3, true, false);
        assertNull(transferOnly.refusal);
        assertEquals(0, transferOnly.usage & SwapchainCreateArguments.USAGE_SAMPLED,
                "transfer-only swapchains are never sampled");
    }

    @Test
    void imageViewsAreCreatedForColourAttachmentSwapchains() {
        assertFalse(VulkanSwapchain.imageViewsWanted(SwapchainCreateArguments.USAGE_TRANSFER_DST));
        assertFalse(VulkanSwapchain.imageViewsWanted(
                SwapchainCreateArguments.USAGE_TRANSFER_DST | SwapchainCreateArguments.USAGE_TRANSFER_SRC));
        assertTrue(VulkanSwapchain.imageViewsWanted(ALL_USAGE));
        assertTrue(VulkanSwapchain.imageViewsWanted(SwapchainCreateArguments.USAGE_COLOR_ATTACHMENT));
    }

    @Test
    void transferDstEntryChainsAfterAcquireAtTransferStage() {
        assertEquals(VK10.VK_PIPELINE_STAGE_TRANSFER_BIT, VulkanSwapchain.transferDstEntrySrcStage());
    }
}
