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
        assertTrue(Lane4Shaders.LOD_FRAGMENT_VANILLA.contains(
                        "vCamDist < nearFade\n                        && ((overlapMask >> subChunkBit) & 1u) != 0u"),
                "Default near fade must be gated on the presented-overlap mask so it "
                        + "cannot open a sky hole where Lane 1 does not present (q-1126)");

        byte[] spirv = ModShaderCompiler.compile(noOverlap, false);
        assertTrue(spirv.length >= 20);
        assertEquals(0x03, spirv[0] & 0xFF);
        assertEquals(0x02, spirv[1] & 0xFF);
    }

    @Test
    void debugKnobsLogLineCarriesBothFlags() {
        assertEquals("[Facet] FACET_LANE4_DEBUG_KNOBS disableBayerFade=true disableOverlapDiscard=false"
                        + " disableOverlapCullSkip=false disableOverlapFragmentDiscard=false"
                        + " dumpTiles=false lightDebug=0",
                Lane4LodFrontend.debugKnobsLine(true, false));
        assertEquals("[Facet] FACET_LANE4_DEBUG_KNOBS disableBayerFade=false disableOverlapDiscard=false"
                        + " disableOverlapCullSkip=true disableOverlapFragmentDiscard=false"
                        + " dumpTiles=true lightDebug=2",
                Lane4LodFrontend.debugKnobsLine(false, false, true, false, true, 2));
    }

    @Test
    void overlapSplitKnobsToggleIndependently() {
        // q-facet-v040-1094: H1 (cull skip) and H2 (fragment discard) must be
        // separable; leg1080 could only cut both at once.
        String prevCull = System.getProperty(Lane4LodFrontend.DISABLE_OVERLAP_CULL_SKIP_PROPERTY);
        String prevFrag = System.getProperty(
                Lane4LodFrontend.DISABLE_OVERLAP_FRAGMENT_DISCARD_PROPERTY);
        String prevProbes = System.getProperty(FacetDebugFlags.PROBES_PROPERTY);
        try {
            System.clearProperty(Lane4LodFrontend.DISABLE_OVERLAP_CULL_SKIP_PROPERTY);
            System.clearProperty(Lane4LodFrontend.DISABLE_OVERLAP_FRAGMENT_DISCARD_PROPERTY);
            System.clearProperty(FacetDebugFlags.PROBES_PROPERTY);
            assertFalse(Lane4LodFrontend.isOverlapCullSkipDisabled());
            assertFalse(Lane4LodFrontend.isOverlapFragmentDiscardDisabled());

            System.setProperty(Lane4LodFrontend.DISABLE_OVERLAP_CULL_SKIP_PROPERTY, "1");
            assertTrue(Lane4LodFrontend.isOverlapCullSkipDisabled());
            assertFalse(Lane4LodFrontend.isOverlapFragmentDiscardDisabled(),
                    "cull-skip knob must not cut the fragment discard");

            System.clearProperty(Lane4LodFrontend.DISABLE_OVERLAP_CULL_SKIP_PROPERTY);
            System.setProperty(FacetDebugFlags.PROBES_PROPERTY,
                    Lane4LodFrontend.DISABLE_OVERLAP_FRAGMENT_DISCARD_PROPERTY + "=true");
            assertFalse(Lane4LodFrontend.isOverlapCullSkipDisabled(),
                    "fragment knob must not cut the cull skip");
            assertTrue(Lane4LodFrontend.isOverlapFragmentDiscardDisabled());
        } finally {
            restoreProperty(Lane4LodFrontend.DISABLE_OVERLAP_CULL_SKIP_PROPERTY, prevCull);
            restoreProperty(Lane4LodFrontend.DISABLE_OVERLAP_FRAGMENT_DISCARD_PROPERTY, prevFrag);
            restoreProperty(FacetDebugFlags.PROBES_PROPERTY, prevProbes);
        }
    }

    @Test
    void lightDebugModesSelectShaderTailsAndCompile() {
        // q-facet-v040-1094 instrument 4: 1=white light, 2=light only, 3=vColor only.
        assertSame(Lane4Shaders.LOD_FRAGMENT_VANILLA, Lane4Shaders.vanillaFragmentSource(false, 0),
                "mode 0 must stay bit-identical to the default source");
        assertSame(Lane4Shaders.LOD_FRAGMENT_VANILLA, Lane4Shaders.vanillaFragmentSource(false, 9),
                "out-of-range mode resolves to normal");

        String white = Lane4Shaders.vanillaFragmentSource(false, 1);
        assertTrue(white.contains("vec3 light = vec3(1.0);"), white);
        assertFalse(white.contains("texture(lightmapTex"), white);
        assertTrue(white.contains("((overlapMask >> subChunkBit) & 1u) != 0u"),
                "light debug must not remove the overlap discard");

        String lightOnly = Lane4Shaders.vanillaFragmentSource(false, 2);
        assertTrue(lightOnly.contains("outColor = vec4(light, 1.0);"), lightOnly);
        assertFalse(lightOnly.contains("fogFactor"), "light-only reading bypasses fog");

        String colorOnly = Lane4Shaders.vanillaFragmentSource(true, 3);
        assertTrue(colorOnly.contains("outColor = vec4(vColor.rgb, vColor.a);"), colorOnly);
        assertFalse(colorOnly.contains("((overlapMask >> subChunkBit) & 1u) != 0u"),
                "combined disable still omits the discard");

        for (String src : new String[]{white, lightOnly, colorOnly}) {
            byte[] spirv = ModShaderCompiler.compile(src, false);
            assertTrue(spirv.length >= 20);
            assertEquals(0x03, spirv[0] & 0xFF);
            assertEquals(0x02, spirv[1] & 0xFF);
        }
    }

    @Test
    void lightDebugModeReadsDirectPropertyThenProbesAndClamps() {
        String prevDirect = System.getProperty(Lane4LodFrontend.LIGHT_DEBUG_PROPERTY);
        String prevProbes = System.getProperty(FacetDebugFlags.PROBES_PROPERTY);
        try {
            System.clearProperty(Lane4LodFrontend.LIGHT_DEBUG_PROPERTY);
            System.clearProperty(FacetDebugFlags.PROBES_PROPERTY);
            assertEquals(0, Lane4LodFrontend.lightDebugMode());

            System.setProperty(FacetDebugFlags.PROBES_PROPERTY,
                    Lane4LodFrontend.LIGHT_DEBUG_PROPERTY + "=2");
            assertEquals(2, Lane4LodFrontend.lightDebugMode());

            System.setProperty(Lane4LodFrontend.LIGHT_DEBUG_PROPERTY, "3");
            assertEquals(3, Lane4LodFrontend.lightDebugMode(),
                    "direct property wins over the probes token");

            System.setProperty(Lane4LodFrontend.LIGHT_DEBUG_PROPERTY, "9");
            assertEquals(0, Lane4LodFrontend.lightDebugMode(), "out-of-range clamps to normal");
        } finally {
            restoreProperty(Lane4LodFrontend.LIGHT_DEBUG_PROPERTY, prevDirect);
            restoreProperty(FacetDebugFlags.PROBES_PROPERTY, prevProbes);
        }
    }

    private static void restoreProperty(String key, String previous) {
        if (previous == null) {
            System.clearProperty(key);
        } else {
            System.setProperty(key, previous);
        }
    }
}
