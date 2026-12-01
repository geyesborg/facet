package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The one layout whose stride and pipeline width disagree, and the rule that fixes it without a second stride.
 * <p>
 * What this test proves: the 32-byte particle-with-normal layout maps to the 28-byte PARTICLE id, and
 * {@link VulkanImmediateFormats#compactedStride(String, int)} says 28 for exactly that layout and leaves every other one
 * at its own width. What it cannot prove is that the compaction is correct in a frame - that is a GPU leg - but the
 * stride contract is the thing that was wrong when the 24-byte normal format was answered with the 28-byte id.
 */
class VulkanImmediateFormatsLayoutTest {

    @Test
    void alphaOffsetNamesTheColourElementsAlphaByte() {
        // The colour element directly follows the position in these layouts (alpha = 12 + 3).
        assertEquals(15, VulkanImmediateFormats.alphaOffset(VulkanImmediateFormats.POSITION_COLOR));
        assertEquals(15, VulkanImmediateFormats.alphaOffset(VulkanImmediateFormats.BLOCK));
        assertEquals(15, VulkanImmediateFormats.alphaOffset(VulkanImmediateFormats.ITEM));
        assertEquals(15, VulkanImmediateFormats.alphaOffset(VulkanImmediateFormats.POSITION_COLOR_TEXGEN));
        // Position and texture coordinate precede the colour here (alpha = 12 + 8 + 3).
        assertEquals(23, VulkanImmediateFormats.alphaOffset(VulkanImmediateFormats.POSITION_TEX_COLOR));
        assertEquals(23, VulkanImmediateFormats.alphaOffset(VulkanImmediateFormats.PARTICLE));
        assertEquals(23, VulkanImmediateFormats.alphaOffset(
                VulkanImmediateFormats.POSITION_TEX_COLOR_NORMAL));
        // Colourless layouts have no per-vertex alpha to read.
        assertEquals(-1, VulkanImmediateFormats.alphaOffset(VulkanImmediateFormats.POSITION_TEX));
        assertEquals(-1, VulkanImmediateFormats.alphaOffset(VulkanImmediateFormats.POSITION));
        assertEquals(-1, VulkanImmediateFormats.alphaOffset(VulkanImmediateFormats.POSITION_TEX_NORMAL));
        assertEquals(-1, VulkanImmediateFormats.alphaOffset(VulkanImmediateFormats.POSITION_NORMAL));
        assertEquals(-1, VulkanImmediateFormats.alphaOffset(
                VulkanImmediateFormats.POSITION_TEX_NORMAL_FLOAT));
        assertEquals(-1, VulkanImmediateFormats.alphaOffset(VulkanImmediateFormats.COMBINE4));
        assertEquals(-1, VulkanImmediateFormats.alphaOffset(0));
        assertEquals(-1, VulkanImmediateFormats.alphaOffset(99));
    }

    /**
     * BH-29: the lighting payload attaches to exactly the layouts that carry a consumable
     * normal - ITEM and the four textured-family normal layouts. Every other layout stays
     * outside the set, which is the payload rule's protective half: a payload on POSITION
     * (the sky dome) overwrote its fog block and drew it as a flat saturated band.
     */
    @Test
    void carriesNormalNamesExactlyTheLitCapableLayouts() {
        assertTrue(VulkanImmediateFormats.carriesNormal(VulkanImmediateFormats.ITEM));
        assertTrue(VulkanImmediateFormats.carriesNormal(
                VulkanImmediateFormats.POSITION_TEX_COLOR_NORMAL));
        assertTrue(VulkanImmediateFormats.carriesNormal(VulkanImmediateFormats.POSITION_TEX_NORMAL));
        assertTrue(VulkanImmediateFormats.carriesNormal(VulkanImmediateFormats.POSITION_NORMAL));
        assertTrue(VulkanImmediateFormats.carriesNormal(
                VulkanImmediateFormats.POSITION_TEX_NORMAL_FLOAT));
        assertFalse(VulkanImmediateFormats.carriesNormal(VulkanImmediateFormats.POSITION_COLOR));
        assertFalse(VulkanImmediateFormats.carriesNormal(VulkanImmediateFormats.POSITION_TEX_COLOR));
        assertFalse(VulkanImmediateFormats.carriesNormal(VulkanImmediateFormats.BLOCK));
        assertFalse(VulkanImmediateFormats.carriesNormal(VulkanImmediateFormats.PARTICLE));
        assertFalse(VulkanImmediateFormats.carriesNormal(VulkanImmediateFormats.POSITION_TEX));
        assertFalse(VulkanImmediateFormats.carriesNormal(VulkanImmediateFormats.POSITION));
        assertFalse(VulkanImmediateFormats.carriesNormal(VulkanImmediateFormats.POSITION_COLOR_TEXGEN));
        assertFalse(VulkanImmediateFormats.carriesNormal(VulkanImmediateFormats.COMBINE4));
        assertFalse(VulkanImmediateFormats.carriesNormal(0));
        assertFalse(VulkanImmediateFormats.carriesNormal(99));
    }

    @Test
    void particleWithTrailingNormalMapsToParticle() {
        assertEquals(VulkanImmediateFormats.PARTICLE,
                VulkanImmediateFormats.layout(VulkanImmediateFormats.LAYOUT_PARTICLE_NORMAL_PAD, 32, 6));
    }

    @Test
    void theUnpaddedParticleLayoutStillMapsToParticle() {
        assertEquals(VulkanImmediateFormats.PARTICLE,
                VulkanImmediateFormats.layout(VulkanImmediateFormats.LAYOUT_PARTICLE, 28, 4));
    }

    @Test
    void compactedStrideCutsOnlyThePaddedParticleLayout() {
        assertEquals(28, VulkanImmediateFormats.compactedStride(VulkanImmediateFormats.LAYOUT_PARTICLE_NORMAL_PAD, 32));
        assertEquals(28, VulkanImmediateFormats.compactedStride(VulkanImmediateFormats.LAYOUT_PARTICLE, 28));
        assertEquals(28, VulkanImmediateFormats.compactedStride(VulkanImmediateFormats.LAYOUT_ITEM, 28));
        assertEquals(24, VulkanImmediateFormats.compactedStride(VulkanImmediateFormats.LAYOUT_POSITION_TEX_COLOR, 24));
        assertEquals(32, VulkanImmediateFormats.compactedStride(VulkanImmediateFormats.LAYOUT_POSITION_TEX_NORMAL_FLOAT,
                32));
        assertEquals(20, VulkanImmediateFormats.compactedStride("something else", 20));
    }

    @Test
    void thePaddedLayoutIsNotMistakenForAStandardOneAtAnotherWidth() {
        // The element list alone is not an identity: the same list at 28 bytes is PARTICLE and must stay so, and the
        // padded list at any other width maps to nothing rather than to a pipeline it does not fit.
        assertEquals(0, VulkanImmediateFormats.layout(VulkanImmediateFormats.LAYOUT_PARTICLE_NORMAL_PAD, 28, 6));
        assertEquals(0, VulkanImmediateFormats.layout(VulkanImmediateFormats.LAYOUT_PARTICLE_NORMAL_PAD, 32, 4));
    }

    @Test
    void particleLayoutsFromModsAreRepackedIntoParticleOrder() {
        assertEquals(VulkanImmediateFormats.PARTICLE,
                VulkanImmediateFormats.layout(VulkanImmediateFormats.LAYOUT_PARTICLE_NORMAL, 31, 5));
        assertEquals(VulkanImmediateFormats.PARTICLE,
                VulkanImmediateFormats.layout(VulkanImmediateFormats.LAYOUT_PARTICLE_LMAP_COLOR, 28, 4));
        assertEquals(28, VulkanImmediateFormats.compactedStride(VulkanImmediateFormats.LAYOUT_PARTICLE_NORMAL, 31));
        org.junit.jupiter.api.Assertions.assertArrayEquals(new int[] {0, 28},
                VulkanImmediateFormats.particleRepack(VulkanImmediateFormats.LAYOUT_PARTICLE_NORMAL, 31));
        // pos+uv stay, then the colour (source bytes 24..27), then the light map (source bytes 20..23).
        org.junit.jupiter.api.Assertions.assertArrayEquals(new int[] {0, 20, 24, 4, 20, 4},
                VulkanImmediateFormats.particleRepack(VulkanImmediateFormats.LAYOUT_PARTICLE_LMAP_COLOR, 28));
        org.junit.jupiter.api.Assertions.assertNull(
                VulkanImmediateFormats.particleRepack(VulkanImmediateFormats.LAYOUT_PARTICLE, 28));
        assertEquals(0, VulkanImmediateFormats.layout(VulkanImmediateFormats.LAYOUT_PARTICLE_NORMAL, 32, 5));
    }
}
