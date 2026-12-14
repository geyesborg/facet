package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import static org.lwjgl.vulkan.VK10.VK_FORMAT_D32_SFLOAT;
import static org.lwjgl.vulkan.VK10.VK_FORMAT_D32_SFLOAT_S8_UINT;
import static org.lwjgl.vulkan.VK10.VK_FORMAT_D24_UNORM_S8_UINT;
import static org.lwjgl.vulkan.VK10.VK_FORMAT_D16_UNORM;
import static org.lwjgl.vulkan.VK10.VK_FORMAT_X8_D24_UNORM_PACK32;
import static org.lwjgl.vulkan.VK10.VK_IMAGE_ASPECT_DEPTH_BIT;
import static org.lwjgl.vulkan.VK10.VK_IMAGE_ASPECT_STENCIL_BIT;

/**
 * Regression pin for VUID-VkImageMemoryBarrier-image-03320 (q-facet-v040-0131): depth layout
 * transitions over stencil-bearing depth targets (such as D32_SFLOAT_S8_UINT on RX 6400 / RADV)
 * must include both depth and stencil aspects via {@link GllessFrameTarget#facet$depthAspectMask}.
 * <p>
 * Execution tests run the mask arithmetic itself - {@code facet$depthAspectMask} and
 * {@code facet$gameClearAspect} are pure functions of the format, so the stencil-bearing and
 * stencil-less cases are verified numerically rather than pinned as text. The barrier seats
 * inside {@code GllessFrameTarget}, {@code CopyReadSide} and {@code VulkanGlTexture} are
 * device-bound, so their wiring remains a documented structural exception.
 */
final class DepthBarrierAspectMaskContractTest {

    private static int depthAspectMask(int depthFormat) throws ReflectiveOperationException {
        Method method = GllessFrameTarget.class.getDeclaredMethod("facet$depthAspectMask", int.class);
        method.setAccessible(true);
        return (int) method.invoke(null, depthFormat);
    }

    private static int gameClearAspect(boolean depth, boolean stencil, int depthFormat)
            throws ReflectiveOperationException {
        Method method = GllessFrameTarget.class.getDeclaredMethod(
                "facet$gameClearAspect", boolean.class, boolean.class, int.class);
        method.setAccessible(true);
        return (int) method.invoke(null, depth, stencil, depthFormat);
    }

    // ---- Execution tests --------------------------------------------------------

    @Test
    void stencilBearingFormatsProduceBothAspects() throws ReflectiveOperationException {
        assertEquals(VK_IMAGE_ASPECT_DEPTH_BIT | VK_IMAGE_ASPECT_STENCIL_BIT,
                depthAspectMask(VK_FORMAT_D32_SFLOAT_S8_UINT),
                "D32_SFLOAT_S8_UINT carries a stencil plane, so its transitions must cover both");
        assertEquals(VK_IMAGE_ASPECT_DEPTH_BIT | VK_IMAGE_ASPECT_STENCIL_BIT,
                depthAspectMask(VK_FORMAT_D24_UNORM_S8_UINT),
                "D24_UNORM_S8_UINT likewise");
    }

    @Test
    void stencilLessFormatsProduceTheDepthAspectAlone() throws ReflectiveOperationException {
        assertEquals(VK_IMAGE_ASPECT_DEPTH_BIT, depthAspectMask(VK_FORMAT_D32_SFLOAT),
                "D32_SFLOAT has no stencil plane: adding the stencil aspect is the VUID-03320 violation");
        assertEquals(VK_IMAGE_ASPECT_DEPTH_BIT, depthAspectMask(VK_FORMAT_X8_D24_UNORM_PACK32));
        assertEquals(VK_IMAGE_ASPECT_DEPTH_BIT, depthAspectMask(VK_FORMAT_D16_UNORM));
    }

    @Test
    void gameClearAspectFollowsTheNamedBuffersAndTheFormat() throws ReflectiveOperationException {
        assertEquals(VK_IMAGE_ASPECT_DEPTH_BIT,
                gameClearAspect(true, false, VK_FORMAT_D32_SFLOAT_S8_UINT),
                "a depth-only clear leaves the stencil plane alone, exactly as GL does");
        assertEquals(VK_IMAGE_ASPECT_DEPTH_BIT | VK_IMAGE_ASPECT_STENCIL_BIT,
                gameClearAspect(true, true, VK_FORMAT_D32_SFLOAT_S8_UINT),
                "a depth+stencil clear over a stencil-bearing format covers both planes");
        assertEquals(VK_IMAGE_ASPECT_DEPTH_BIT,
                gameClearAspect(true, true, VK_FORMAT_D32_SFLOAT),
                "a stencil clear over a stencil-less format has no plane to land on");
        assertEquals(VK_IMAGE_ASPECT_STENCIL_BIT,
                gameClearAspect(false, true, VK_FORMAT_D24_UNORM_S8_UINT),
                "a stencil-only clear names only the stencil aspect");
        assertEquals(0, gameClearAspect(false, false, VK_FORMAT_D32_SFLOAT_S8_UINT),
                "a clear of neither buffer records no aspect");
    }

    /** A pass that loads a shared colour image reads it, so the barrier in front has to allow the read. */
    @Test
    void sharedColourImagesCanBeLoadedAfterTheirTransition() {
        int attachment = org.lwjgl.vulkan.VK10.VK_ACCESS_COLOR_ATTACHMENT_READ_BIT
                | org.lwjgl.vulkan.VK10.VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT;
        assertEquals(attachment, VulkanGlTexture.WORKING_ACCESS & attachment);
    }

    // ---- Documented structural exception ---------------

    /**
     * Structural exception: the barrier seats record {@code VkImageMemoryBarrier}s on a live
     * device, so their wiring cannot execute on a CPU-only harness. The mask arithmetic they
     * must use is executed above; this pin certifies no seat reopens the bare-aspect form.
     */
    @Test
    void barrierSeatsUseTheStencilAwareMask() throws Exception {
        String frameTarget = Files.readString(Path.of(
                "src/main/java/org/soutalab/facet/vulkan/GllessFrameTarget.java"));
        assertFalse(frameTarget.contains("depthBarrier.subresourceRange().set(VK_IMAGE_ASPECT_DEPTH_BIT"),
                "GllessFrameTarget must use depthAspectMask() for every depthBarrier, never bare VK_IMAGE_ASPECT_DEPTH_BIT");

        String copyReadSide = Files.readString(Path.of(
                "src/main/java/org/soutalab/facet/vulkan/CopyReadSide.java"));
        assertFalse(copyReadSide.contains(".subresourceRange().set(org.lwjgl.vulkan.VK10.VK_IMAGE_ASPECT_DEPTH_BIT"),
                "CopyReadSide depth copy barriers must use facet$depthAspectMask");
        assertTrue(copyReadSide.contains("GllessFrameTarget.facet$depthAspectMask("),
                "CopyReadSide must derive depth barrier aspect mask from VulkanDepthFormat");

        String texture = Files.readString(Path.of(
                "src/main/java/org/soutalab/facet/vulkan/VulkanGlTexture.java"));
        int start = texture.indexOf("public static VulkanGlTexture shareExternalDepth(");
        assertTrue(start >= 0);
        String body = texture.substring(start, texture.indexOf("}", start));
        assertTrue(body.contains("GllessFrameTarget.facet$depthAspectMask("),
                "shareExternalDepth must pass stencil-aware depth aspect mask for foreign depth barriers");
        assertFalse(body.contains("VK_IMAGE_ASPECT_DEPTH_BIT"),
                "shareExternalDepth must not hardcode VK_IMAGE_ASPECT_DEPTH_BIT");
    }
}
