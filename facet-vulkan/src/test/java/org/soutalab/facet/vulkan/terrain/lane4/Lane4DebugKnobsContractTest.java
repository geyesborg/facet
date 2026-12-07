package org.soutalab.facet.vulkan.terrain.lane4;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.FacetDebugFlags;
import org.soutalab.facet.vulkan.shader.ModShaderCompiler;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contracts for Lane 4 Option A (Pack OFF) flicker-discrimination debug knobs (q-facet-v040-0479):
 * <ul>
 *   <li>Both knobs default to OFF ({@code false}) and preserve bit-identical default shader
 *       source and {@code nearFade} radius.</li>
 *   <li>Both knobs can be enabled independently via direct {@code -D} JVM properties (both
 *       {@code =true} and {@code =1}) or via {@code -Dfacet.debug.probes}.</li>
 *   <li>Disabling overlap discard removes the {@code nearOverlapMask16} discard block from the
 *       vanilla fragment shader while preserving valid SPIR-V compilation and Bayer fade.</li>
 *   <li>Disabling Bayer fade zeroes the effective {@code nearFade} radius pushed to the shader.</li>
 * </ul>
 */
class Lane4DebugKnobsContractTest {

    @Test
    void knobsDefaultOffAndToggleIndependentlyViaDirectPropertyOrProbes() {
        String prevBayer = System.getProperty(Lane4LodFrontend.DISABLE_BAYER_FADE_PROPERTY);
        String prevOverlap = System.getProperty(Lane4LodFrontend.DISABLE_OVERLAP_DISCARD_PROPERTY);
        String prevProbes = System.getProperty(FacetDebugFlags.PROBES_PROPERTY);
        try {
            System.clearProperty(Lane4LodFrontend.DISABLE_BAYER_FADE_PROPERTY);
            System.clearProperty(Lane4LodFrontend.DISABLE_OVERLAP_DISCARD_PROPERTY);
            System.clearProperty(FacetDebugFlags.PROBES_PROPERTY);

            assertFalse(Lane4LodFrontend.isBayerFadeDisabled());
            assertFalse(Lane4LodFrontend.isOverlapDiscardDisabled());

            System.setProperty(Lane4LodFrontend.DISABLE_BAYER_FADE_PROPERTY, "1");
            assertTrue(Lane4LodFrontend.isBayerFadeDisabled());
            assertFalse(Lane4LodFrontend.isOverlapDiscardDisabled());

            System.setProperty(Lane4LodFrontend.DISABLE_BAYER_FADE_PROPERTY, "0");
            System.setProperty(Lane4LodFrontend.DISABLE_OVERLAP_DISCARD_PROPERTY, "true");
            assertFalse(Lane4LodFrontend.isBayerFadeDisabled());
            assertTrue(Lane4LodFrontend.isOverlapDiscardDisabled());

            System.clearProperty(Lane4LodFrontend.DISABLE_BAYER_FADE_PROPERTY);
            System.clearProperty(Lane4LodFrontend.DISABLE_OVERLAP_DISCARD_PROPERTY);
            System.setProperty(FacetDebugFlags.PROBES_PROPERTY,
                    Lane4LodFrontend.DISABLE_BAYER_FADE_PROPERTY + "=true,"
                            + Lane4LodFrontend.DISABLE_OVERLAP_DISCARD_PROPERTY + "=1");
            assertTrue(Lane4LodFrontend.isBayerFadeDisabled());
            assertTrue(Lane4LodFrontend.isOverlapDiscardDisabled());
        } finally {
            restoreProperty(Lane4LodFrontend.DISABLE_BAYER_FADE_PROPERTY, prevBayer);
            restoreProperty(Lane4LodFrontend.DISABLE_OVERLAP_DISCARD_PROPERTY, prevOverlap);
            restoreProperty(FacetDebugFlags.PROBES_PROPERTY, prevProbes);
        }
    }

    @Test
    void effectiveNearFadeZeroesOnlyWhenBayerFadeDisabled() {
        assertEquals(192.0f, Lane4LodFrontend.effectiveNearFade(192.0f, false));
        assertEquals(0.0f, Lane4LodFrontend.effectiveNearFade(192.0f, true));
    }

    @Test
    void vanillaFragmentSourceDefaultIsBitIdenticalAndDisabledOverlapCompilesToSpirv() {
        assertSame(Lane4Shaders.LOD_FRAGMENT_VANILLA, Lane4Shaders.vanillaFragmentSource(false),
                "Default path must return the exact LOD_FRAGMENT_VANILLA constant");

        String noOverlap = Lane4Shaders.vanillaFragmentSource(true);
        assertFalse(noOverlap.contains("((overlapMask >> subChunkBit) & 1u) != 0u"),
                "Overlap discard branch must be omitted when disabled");
        assertTrue(noOverlap.contains("bayer4x4("),
                "Disabling overlap discard must leave Bayer fade intact");

        byte[] spirv = ModShaderCompiler.compile(noOverlap, false);
        assertTrue(spirv.length >= 20);
        assertEquals(0x03, spirv[0] & 0xFF);
        assertEquals(0x02, spirv[1] & 0xFF);
    }

    @Test
    void debugKnobsLogLineCarriesBothFlags() {
        assertEquals("[Facet] FACET_LANE4_DEBUG_KNOBS disableBayerFade=true disableOverlapDiscard=false",
                Lane4LodFrontend.debugKnobsLine(true, false));
    }

    private static void restoreProperty(String key, String previous) {
        if (previous == null) {
            System.clearProperty(key);
        } else {
            System.setProperty(key, previous);
        }
    }
}
