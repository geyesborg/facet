package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pins the chain-pair owner sharing and MRT slot-count preservation rules used by
 * {@code Lane2ImmediateRecorder pack terrain recording} so separate Iris FBOs attaching
 * the same {@code colortex0} (clear / solid / cutout / translucent) draw into one shared chain-pair
 * image without discarding previously allocated extra MRT slots.
 */
class PackTerrainColorPublishTest {




    @Test
    void neverPreTransformsModProgramBatches() {
        assertTrue(Lane2ImmediateRecorder.facet$allowPreTransform(false, false, true));
        assertFalse(Lane2ImmediateRecorder.facet$allowPreTransform(false, true, true));
        assertFalse(Lane2ImmediateRecorder.facet$allowPreTransform(true, false, true));
        assertFalse(Lane2ImmediateRecorder.facet$allowPreTransform(false, false, false));
    }

    @Test
    void unifiesDepthAttachedRawFbosByColorAndDepthWhileKeepingDepthFreeCompositeIsolated() {
        // gbuffers_entities (fbo 228), gbuffers_terrain (fbo 635), gbuffers_translucent (fbo 637)
        // all attach (colortex0=128, depthtex0=5) and must share one canonical chain pair.
        long entitiesId = RenderTargetRegistry.rawTargetIdentity(228, 128, 5);
        long terrainId = RenderTargetRegistry.rawTargetIdentity(635, 128, 5);
        long translucentId = RenderTargetRegistry.rawTargetIdentity(637, 128, 5);
        assertEquals(entitiesId, terrainId);
        assertEquals(terrainId, translucentId);
        assertTrue(RenderTargetRegistry.isRawColorDepthIdentity(terrainId));

        // Depth-free composite FBO (fbo 193) attaching colortex0=128 without depth is keyed by its
        // colour texture since the #440 fix - and stays out of the depth-attached family's canonical
        // pair, which is the isolation this test exists for: same colour texture, different identity.
        long compositeId = RenderTargetRegistry.rawTargetIdentity(193, 128, 0);
        assertFalse(RenderTargetRegistry.isRawColorDepthIdentity(compositeId));
        assertEquals(RenderTargetRegistry.rawColorTextureIdentity(128), compositeId);
        assertFalse(compositeId == terrainId,
                "the depth-free composite must not collapse onto the G-buffer family's pair");

        // Shadow FBOs attaching (shadowcolor0=180, shadowtex0=178) share a distinct canonical pair.
        long shadowId = RenderTargetRegistry.rawTargetIdentity(632, 180, 178);
        assertTrue(RenderTargetRegistry.isRawColorDepthIdentity(shadowId));
        assertFalse(shadowId == terrainId);
    }

    @Test
    void countsLeadingContiguousColorAttachments() {
        assertEquals(0, Lane2ImmediateRecorder.facet$leadingColorAttachmentCount(null));
        assertEquals(0, Lane2ImmediateRecorder.facet$leadingColorAttachmentCount(new int[0]));
        assertEquals(0, Lane2ImmediateRecorder.facet$leadingColorAttachmentCount(new int[] {0, 132}));
        assertEquals(1, Lane2ImmediateRecorder.facet$leadingColorAttachmentCount(new int[] {128, 0, 134}));
        assertEquals(3, Lane2ImmediateRecorder.facet$leadingColorAttachmentCount(new int[] {128, 132, 134, 0}));
    }

    @Test
    void handsOffColorFromDepthFreePublishedOwnerWhenDepthAttachedPassCannotDirectlyReusePair() {
        long translucent = 0x40008300005L;
        long deferred1 = 0x100000000bfL;
        long mainId = 0x3abe1c9eL;
        // Depth-free deferred1 owns colortex0 ALT (tex 131); depth-attached gbuffers_water cannot reuse
        // 0x100000000bf directly (ownerDepthMatches=false) so it must hand off colour from deferred1.
        assertEquals(deferred1, Lane2ImmediateRecorder.facet$resolvePackTerrainColorHandoffSource(
                translucent, translucent, deferred1, mainId, mainId, true, true, false, true, true));

        // No handoff when depth already matched (direct reuse), when owner was not yet acquired,
        // when size mismatches, or when owner is main/self/absent.
        assertEquals(0L, Lane2ImmediateRecorder.facet$resolvePackTerrainColorHandoffSource(
                translucent, deferred1, deferred1, mainId, mainId, true, true, true, true, true));
        assertEquals(0L, Lane2ImmediateRecorder.facet$resolvePackTerrainColorHandoffSource(
                translucent, translucent, deferred1, mainId, mainId, true, true, false, false, true));
        assertEquals(0L, Lane2ImmediateRecorder.facet$resolvePackTerrainColorHandoffSource(
                translucent, translucent, deferred1, mainId, mainId, true, false, false, true, true));
        assertEquals(0L, Lane2ImmediateRecorder.facet$resolvePackTerrainColorHandoffSource(
                translucent, translucent, mainId, mainId, mainId, true, true, false, true, true));
        assertEquals(0L, Lane2ImmediateRecorder.facet$resolvePackTerrainColorHandoffSource(
                translucent, translucent, translucent, mainId, mainId, true, true, false, true, true));
        assertEquals(0L, Lane2ImmediateRecorder.facet$resolvePackTerrainColorHandoffSource(
                translucent, translucent, Long.MIN_VALUE, mainId, mainId, true, true, false, true, true));
        // An owner whose pair was last written in an earlier frame holds the previous frame's final image; handing
        // that off would feed it back into this frame's gbuffer (white-out measured 2026-11-22, solid from 0xc2).
        assertEquals(0L, Lane2ImmediateRecorder.facet$resolvePackTerrainColorHandoffSource(
                translucent, translucent, deferred1, mainId, mainId, true, true, false, true, false));
    }

    @Test
    void preservesDepthForMultiTargetImmediateWindowsWithDepthAttachment() {
        assertTrue(Lane2ImmediateRecorder.facet$preserveWindowDepth(true, true));
        assertFalse(Lane2ImmediateRecorder.facet$preserveWindowDepth(true, false));
        assertFalse(Lane2ImmediateRecorder.facet$preserveWindowDepth(false, true));
        assertFalse(Lane2ImmediateRecorder.facet$preserveWindowDepth(false, false));
    }
}
