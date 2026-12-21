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
 * <p>
 * {@code GL_MIRROR_CLAMP_TO_EDGE} splits by feature state (#2747): where the created device
 * carries {@code samplerMirrorClampToEdge} it answers
 * {@code VK_SAMPLER_ADDRESS_MODE_MIRROR_CLAMP_TO_EDGE}; where it does not, the disclosed fallback
 * is exactly the historical {@code CLAMP_TO_EDGE}. No other answer may depend on the feature
 * state, and the direct route must give the same answers in both states.
 */
class SamplerWrapModeTest {

    /** {@code GL_CLAMP}: legacy, no core Vulkan equivalent. */
    private static final int GL_CLAMP = 0x2900;
    /** {@code GL_MIRROR_CLAMP}: no Vulkan address mode serves it. */
    private static final int GL_MIRROR_CLAMP = 0x8742;
    /** {@code GL_MIRROR_CLAMP_TO_EDGE}: served only where the device feature is enabled (#2747). */
    private static final int GL_MIRROR_CLAMP_TO_EDGE = 0x8743;
    /** {@code GL_MIRROR_CLAMP_TO_BORDER}: no Vulkan address mode serves it. */
    private static final int GL_MIRROR_CLAMP_TO_BORDER = 0x8912;

    @Test
    void theFourServedModesMapOneToOneInBothFeatureStates() {
        for (boolean mirrorClampEnabled : new boolean[] {false, true}) {
            assertEquals(SamplerWrapMode.VK_SAMPLER_ADDRESS_MODE_REPEAT,
                    SamplerWrapMode.addressModeOf(0x2901, mirrorClampEnabled));
            assertEquals(SamplerWrapMode.VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE,
                    SamplerWrapMode.addressModeOf(0x812F, mirrorClampEnabled));
            assertEquals(SamplerWrapMode.VK_SAMPLER_ADDRESS_MODE_MIRRORED_REPEAT,
                    SamplerWrapMode.addressModeOf(0x8370, mirrorClampEnabled));
            assertEquals(SamplerWrapMode.VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_BORDER,
                    SamplerWrapMode.addressModeOf(0x812D, mirrorClampEnabled));
        }
    }

    @Test
    void theAddressModesAreTheVulkanSpecValues() {
        assertEquals(0, SamplerWrapMode.VK_SAMPLER_ADDRESS_MODE_REPEAT);
        assertEquals(1, SamplerWrapMode.VK_SAMPLER_ADDRESS_MODE_MIRRORED_REPEAT);
        assertEquals(2, SamplerWrapMode.VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE);
        assertEquals(3, SamplerWrapMode.VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_BORDER);
        assertEquals(4, SamplerWrapMode.VK_SAMPLER_ADDRESS_MODE_MIRROR_CLAMP_TO_EDGE);
        assertEquals(GL_MIRROR_CLAMP_TO_EDGE, SamplerWrapMode.GL_MIRROR_CLAMP_TO_EDGE);
    }

    @Test
    void mirrorClampToEdgeIsServedWhereTheFeatureIsEnabled() {
        assertEquals(SamplerWrapMode.VK_SAMPLER_ADDRESS_MODE_MIRROR_CLAMP_TO_EDGE,
                SamplerWrapMode.addressModeOf(GL_MIRROR_CLAMP_TO_EDGE, true),
                "a device carrying samplerMirrorClampToEdge honours the recorded wrap");
        assertNotEquals(SamplerWrapMode.VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE,
                SamplerWrapMode.addressModeOf(GL_MIRROR_CLAMP_TO_EDGE, true));
        assertNotEquals(SamplerWrapMode.VK_SAMPLER_ADDRESS_MODE_MIRRORED_REPEAT,
                SamplerWrapMode.addressModeOf(GL_MIRROR_CLAMP_TO_EDGE, true),
                "mirror-clamp is its own mode, not mirrored repeat");
    }

    @Test
    void mirrorClampToEdgeKeepsTheDisclosedClampFallbackWithoutTheFeature() {
        // The fallback is a condition of #2747, not a footnote: a device without the feature
        // (unreported, or pre-1.2) gets exactly the behaviour it had before the enable, and
        // answering the mirror-clamp mode there would be invalid usage.
        assertEquals(SamplerWrapMode.VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE,
                SamplerWrapMode.addressModeOf(GL_MIRROR_CLAMP_TO_EDGE, false),
                "without samplerMirrorClampToEdge the wrap samples clamped to the edge, as before");
    }

    @Test
    void onlyMirrorClampToEdgeDependsOnTheFeatureState() {
        for (int value = -1; value <= 0xFFFF; value++) {
            int without = SamplerWrapMode.addressModeOf(value, false);
            int with = SamplerWrapMode.addressModeOf(value, true);
            if (value == GL_MIRROR_CLAMP_TO_EDGE) {
                assertNotEquals(without, with, "0x8743 is the one feature-gated answer");
            } else {
                assertEquals(without, with,
                        "0x" + Integer.toHexString(value) + " must not depend on the feature state");
            }
        }
    }

    @Test
    void glsUnrecordedDefaultRepeatsAsBefore() {
        // An unrecorded wrap reads as GL's initial GL_REPEAT, which the boolean also answered as repeat.
        for (boolean mirrorClampEnabled : new boolean[] {false, true}) {
            assertEquals(SamplerWrapMode.VK_SAMPLER_ADDRESS_MODE_REPEAT,
                    SamplerWrapMode.addressModeOf(SamplerWrapMode.GL_REPEAT, mirrorClampEnabled));
        }
    }

    @Test
    void legacyAndUnknownValuesKeepTheHistoricalClampInBothFeatureStates() {
        for (boolean mirrorClampEnabled : new boolean[] {false, true}) {
            for (int value : new int[] {GL_CLAMP, GL_MIRROR_CLAMP, GL_MIRROR_CLAMP_TO_BORDER,
                    0, -1, 0x1234, Integer.MAX_VALUE}) {
                assertEquals(SamplerWrapMode.VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE,
                        SamplerWrapMode.addressModeOf(value, mirrorClampEnabled),
                        "0x" + Integer.toHexString(value) + " samples clamped to the edge, as it did before");
            }
        }
    }

    @Test
    void mirroredAndBorderAreNoLongerCollapsedIntoClamp() {
        int clamp = SamplerWrapMode.addressModeOf(SamplerWrapMode.GL_CLAMP_TO_EDGE, true);
        int mirrored = SamplerWrapMode.addressModeOf(SamplerWrapMode.GL_MIRRORED_REPEAT, true);
        int border = SamplerWrapMode.addressModeOf(SamplerWrapMode.GL_CLAMP_TO_BORDER, true);
        int repeat = SamplerWrapMode.addressModeOf(SamplerWrapMode.GL_REPEAT, true);
        assertNotEquals(clamp, mirrored);
        assertNotEquals(clamp, border);
        assertNotEquals(mirrored, border);
        assertNotEquals(repeat, mirrored);
    }

    @Test
    void theDirectRouteAnswersTheSameTableInBothFeatureStates() {
        // The sink's sampler creation reads facet$addressModeOf - the seam this test
        // exercises - so every recorded wrap resolves through this one mapping on both
        // routes, feature state included. The mirror-clamp family and GL_CLAMP used to
        // diverge: the mirror clamped them to the edge while the direct route repeated them.
        for (boolean mirrorClampEnabled : new boolean[] {false, true}) {
            for (int value = -1; value <= 0xFFFF; value++) {
                assertEquals(SamplerWrapMode.addressModeOf(value, mirrorClampEnabled),
                        VulkanDirectGlSink.facet$addressModeOf(value, mirrorClampEnabled),
                        "0x" + Integer.toHexString(value) + " samples the same on both routes");
            }
        }
    }

    @Test
    void theDirectRouteSplitsMirrorClampByFeatureStateToo() {
        assertEquals(SamplerWrapMode.VK_SAMPLER_ADDRESS_MODE_MIRROR_CLAMP_TO_EDGE,
                VulkanDirectGlSink.facet$addressModeOf(GL_MIRROR_CLAMP_TO_EDGE, true));
        assertEquals(SamplerWrapMode.VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE,
                VulkanDirectGlSink.facet$addressModeOf(GL_MIRROR_CLAMP_TO_EDGE, false),
                "the direct route keeps the disclosed clamp fallback without the feature");
        for (boolean mirrorClampEnabled : new boolean[] {false, true}) {
            for (int value : new int[] {GL_CLAMP, GL_MIRROR_CLAMP, GL_MIRROR_CLAMP_TO_BORDER}) {
                assertEquals(SamplerWrapMode.VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE,
                        VulkanDirectGlSink.facet$addressModeOf(value, mirrorClampEnabled),
                        "0x" + Integer.toHexString(value) + " clamps on the direct route, not repeats");
            }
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
        assertEquals("MIRROR_CLAMP_TO_EDGE",
                SamplerWrapMode.nameOf(SamplerWrapMode.VK_SAMPLER_ADDRESS_MODE_MIRROR_CLAMP_TO_EDGE));
        assertEquals("UNKNOWN(9)", SamplerWrapMode.nameOf(9));
    }
}
