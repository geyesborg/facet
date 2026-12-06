package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VK13;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract tests for the winHead hot-path optimizations:
 * <ol>
 *   <li>{@link PresentSwapchain#facet$publishedCacheNeedsRebuild} does not falsely miss on
 *       direct-present swapchain image rotation when no frame image is published.</li>
 *   <li>{@link FullscreenPassPipeline#hudCacheSrcStage} / {@link FullscreenPassPipeline#hudCacheSrcAccess}
 *       narrow HUD cache barrier source stages away from {@code ALL_COMMANDS_BIT}.</li>
 *   <li>{@link GllessFrameTarget#facet$chainPairColorsSteady} detects steady-state chain pairs
 *       so {@code ensureChainPairColors} skips redundant {@code extraColorImageSnapshot()} copies.</li>
 * </ol>
 */
class WinHeadOptContractTest {

    @Test
    void publishedCacheDoesNotMissOnSwapchainRotationWhenNoFrameImageIsPublished() {
        long version = 7L;
        long pairs = 12L;
        assertFalse(PresentSwapchain.facet$publishedCacheNeedsRebuild(
                        version, version, pairs, pairs,
                        false, 0x200L, 0x100L),
                "rotating direct-present swapchain image must not invalidate cache when hasFrameImage is false");
        assertFalse(PresentSwapchain.facet$publishedCacheNeedsRebuild(
                        version, version, pairs, pairs,
                        false, 0x300L, 0x100L),
                "subsequent swapchain rotation must continue hitting the cache");
    }

    @Test
    void publishedCacheInvalidatesWhenFrameImageIsPublishedAndRotates() {
        long version = 7L;
        long pairs = 12L;
        assertFalse(PresentSwapchain.facet$publishedCacheNeedsRebuild(
                        version, version, pairs, pairs,
                        true, 0x100L, 0x100L),
                "same frame image still hits");
        assertTrue(PresentSwapchain.facet$publishedCacheNeedsRebuild(
                        version, version, pairs, pairs,
                        true, 0x200L, 0x100L),
                "frame image rotation must invalidate cache when a frame-image name is published");
    }

    @Test
    void publishedCacheStillInvalidatesOnVersionOrPairGenerationChange() {
        assertTrue(PresentSwapchain.facet$publishedCacheNeedsRebuild(
                8L, 7L, 12L, 12L, false, 0x100L, 0x100L));
        assertTrue(PresentSwapchain.facet$publishedCacheNeedsRebuild(
                7L, 7L, 13L, 12L, false, 0x100L, 0x100L));
    }

    @Test
    void hudCacheBarrierSrcStageIsNarrowedForKnownLayouts() {
        assertEquals(VK13.VK_PIPELINE_STAGE_2_NONE,
                FullscreenPassPipeline.hudCacheSrcStage(VK10.VK_IMAGE_LAYOUT_UNDEFINED));
        assertEquals(0L,
                FullscreenPassPipeline.hudCacheSrcAccess(VK10.VK_IMAGE_LAYOUT_UNDEFINED));

        assertEquals(VK13.VK_PIPELINE_STAGE_2_FRAGMENT_SHADER_BIT,
                FullscreenPassPipeline.hudCacheSrcStage(VK10.VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL));
        assertEquals(0L,
                FullscreenPassPipeline.hudCacheSrcAccess(VK10.VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL));

        assertEquals(VK13.VK_PIPELINE_STAGE_2_COLOR_ATTACHMENT_OUTPUT_BIT,
                FullscreenPassPipeline.hudCacheSrcStage(VulkanTerrainPipeline.COLOR_ATTACHMENT_LAYOUT));
        assertEquals(VK13.VK_ACCESS_2_COLOR_ATTACHMENT_WRITE_BIT,
                FullscreenPassPipeline.hudCacheSrcAccess(VulkanTerrainPipeline.COLOR_ATTACHMENT_LAYOUT));

        assertEquals(VK13.VK_PIPELINE_STAGE_2_EARLY_FRAGMENT_TESTS_BIT
                        | VK13.VK_PIPELINE_STAGE_2_LATE_FRAGMENT_TESTS_BIT,
                FullscreenPassPipeline.hudCacheSrcStage(VulkanTerrainPipeline.DEPTH_ATTACHMENT_LAYOUT));
        assertEquals(VK13.VK_ACCESS_2_DEPTH_STENCIL_ATTACHMENT_WRITE_BIT,
                FullscreenPassPipeline.hudCacheSrcAccess(VulkanTerrainPipeline.DEPTH_ATTACHMENT_LAYOUT));

        assertEquals(VK13.VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT,
                FullscreenPassPipeline.hudCacheSrcStage(VK10.VK_IMAGE_LAYOUT_GENERAL));
        assertEquals(VK13.VK_ACCESS_2_MEMORY_READ_BIT | VK13.VK_ACCESS_2_MEMORY_WRITE_BIT,
                FullscreenPassPipeline.hudCacheSrcAccess(VK10.VK_IMAGE_LAYOUT_GENERAL));
    }

    @Test
    void chainPairColorsSteadyPredicateSkipsOnlyWhenExtentFormatAndExtrasMatch() {
        assertTrue(GllessFrameTarget.facet$chainPairColorsSteady(true, true, 0, 1));
        assertTrue(GllessFrameTarget.facet$chainPairColorsSteady(true, true, 2, 3));

        assertFalse(GllessFrameTarget.facet$chainPairColorsSteady(false, true, 2, 3),
                "extent change must not take steady-state fast path");
        assertFalse(GllessFrameTarget.facet$chainPairColorsSteady(true, false, 2, 3),
                "format-class change must not take steady-state fast path");
        assertFalse(GllessFrameTarget.facet$chainPairColorsSteady(true, true, 2, 4),
                "growing attachment count must not take steady-state fast path");
        assertFalse(GllessFrameTarget.facet$chainPairColorsSteady(true, true, 2, 1),
                "shrinking attachment count must not take steady-state fast path");
    }
}
