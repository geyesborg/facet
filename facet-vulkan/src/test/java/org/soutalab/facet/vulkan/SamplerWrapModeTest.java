package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

/**
 * The wrap-mode mapping contract: a recorded {@code GL_TEXTURE_WRAP_S} / {@code GL_TEXTURE_WRAP_T}
 * maps to the {@code VkSamplerAddressMode} that honours it - all four core modes one to one, so
 * {@code GL_MIRRORED_REPEAT} and {@code GL_CLAMP_TO_BORDER} no longer collapse into the clamp a
 * repeat boolean answered - while legacy and invalid values keep the mirror's historical
 * {@code CLAMP_TO_EDGE}.
 */
class SamplerWrapModeTest {

    /** {@code GL_CLAMP}: legacy, no core Vulkan equivalent. */
    private static final int GL_CLAMP = 0x2900;
    /** {@code GL_MIRROR_CLAMP}: needs a device feature this engine does not enable. */
    private static final int GL_MIRROR_CLAMP = 0x8742;
    /** {@code GL_MIRROR_CLAMP_TO_EDGE}: needs a device feature this engine does not enable. */
    private static final int GL_MIRROR_CLAMP_TO_EDGE = 0x8743;
    /** {@code GL_MIRROR_CLAMP_TO_BORDER}: needs a device feature this engine does not enable. */
    private static final int GL_MIRROR_CLAMP_TO_BORDER = 0x8912;

    @Test
    void theFourServedModesMapOneToOne() {
        assertEquals(SamplerWrapMode.VK_SAMPLER_ADDRESS_MODE_REPEAT,
                SamplerWrapMode.addressModeOf(0x2901));
        assertEquals(SamplerWrapMode.VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE,
                SamplerWrapMode.addressModeOf(0x812F));
        assertEquals(SamplerWrapMode.VK_SAMPLER_ADDRESS_MODE_MIRRORED_REPEAT,
                SamplerWrapMode.addressModeOf(0x8370));
        assertEquals(SamplerWrapMode.VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_BORDER,
                SamplerWrapMode.addressModeOf(0x812D));
    }

    @Test
    void theAddressModesAreTheVulkanSpecValues() {
        assertEquals(0, SamplerWrapMode.VK_SAMPLER_ADDRESS_MODE_REPEAT);
        assertEquals(1, SamplerWrapMode.VK_SAMPLER_ADDRESS_MODE_MIRRORED_REPEAT);
        assertEquals(2, SamplerWrapMode.VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE);
        assertEquals(3, SamplerWrapMode.VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_BORDER);
    }

    @Test
    void glsUnrecordedDefaultRepeatsAsBefore() {
        // An unrecorded wrap reads as GL's initial GL_REPEAT, which the boolean also answered as repeat.
        assertEquals(SamplerWrapMode.VK_SAMPLER_ADDRESS_MODE_REPEAT,
                SamplerWrapMode.addressModeOf(SamplerWrapMode.GL_REPEAT));
    }

    @Test
    void legacyAndUnknownValuesKeepTheHistoricalClamp() {
        for (int value : new int[] {GL_CLAMP, GL_MIRROR_CLAMP_TO_EDGE, 0, -1, 0x1234, Integer.MAX_VALUE}) {
            assertEquals(SamplerWrapMode.VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE, SamplerWrapMode.addressModeOf(value),
                    "0x" + Integer.toHexString(value) + " samples clamped to the edge, as it did before");
        }
    }

    @Test
    void mirroredAndBorderAreNoLongerCollapsedIntoClamp() {
        int clamp = SamplerWrapMode.addressModeOf(SamplerWrapMode.GL_CLAMP_TO_EDGE);
        int mirrored = SamplerWrapMode.addressModeOf(SamplerWrapMode.GL_MIRRORED_REPEAT);
        int border = SamplerWrapMode.addressModeOf(SamplerWrapMode.GL_CLAMP_TO_BORDER);
        int repeat = SamplerWrapMode.addressModeOf(SamplerWrapMode.GL_REPEAT);
        assertNotEquals(clamp, mirrored);
        assertNotEquals(clamp, border);
        assertNotEquals(mirrored, border);
        assertNotEquals(repeat, mirrored);
    }

    @Test
    void theDirectRouteAnswersTheSameTable() {
        // The sink's sampler creation reads facet$addressModeOf - the seam this test
        // exercises - so every recorded wrap resolves through this one mapping on both
        // routes. The mirror-clamp family and GL_CLAMP used to diverge: the mirror
        // clamped them to the edge while the direct route repeated them.
        for (int value = -1; value <= 0xFFFF; value++) {
            assertEquals(SamplerWrapMode.addressModeOf(value),
                    VulkanDirectGlSink.facet$addressModeOf(value),
                    "0x" + Integer.toHexString(value) + " samples the same on both routes");
        }
    }

    @Test
    void theDirectRouteClampsTheUnservedWrapsToo() {
        for (int value : new int[] {GL_CLAMP, GL_MIRROR_CLAMP, GL_MIRROR_CLAMP_TO_EDGE,
                GL_MIRROR_CLAMP_TO_BORDER}) {
            assertEquals(SamplerWrapMode.VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE,
                    VulkanDirectGlSink.facet$addressModeOf(value),
                    "0x" + Integer.toHexString(value) + " clamps on the direct route, not repeats");
        }
    }

    @Test
    void modesHaveDiagnosticNames() {
        assertEquals("REPEAT", SamplerWrapMode.nameOf(SamplerWrapMode.VK_SAMPLER_ADDRESS_MODE_REPEAT));
        assertEquals("CLAMP_TO_EDGE", SamplerWrapMode.nameOf(SamplerWrapMode.VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE));
        assertEquals("MIRRORED_REPEAT",
                SamplerWrapMode.nameOf(SamplerWrapMode.VK_SAMPLER_ADDRESS_MODE_MIRRORED_REPEAT));
        assertEquals("CLAMP_TO_BORDER",
                SamplerWrapMode.nameOf(SamplerWrapMode.VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_BORDER));
        assertEquals("UNKNOWN(9)", SamplerWrapMode.nameOf(9));
    }
}
