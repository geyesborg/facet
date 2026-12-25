package org.soutalab.facet.shader.transform;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * Perf seat 193 (#1822): {@code patchCaveSkyholeClouds} ran three full-source
 * regex {@code replaceAll} scans on every fragment, even though every one of
 * its patterns requires the literal {@code skyhole}. The scan is now skipped
 * when that literal is absent; when it is present the original patterns still
 * decide, so near-miss spellings stay untouched exactly as before.
 */
class CompatibilityTransformerSkyholeAbsentLiteralScanContractTest {

    @Test
    void absentLiteralReturnsTheSameFragmentWithoutScanning() {
        String fragment = """
                #version 330 core
                uniform float caveDetection;
                void main() {
                    VolumetricClouds.rgb *= 1.0 - caveFactor;
                    VolumetricClouds.a = mix(VolumetricClouds.a, 1.0, caveFactor);
                    float sky = isSky ? caveDetection * caveFactor : 0.0;
                }
                """;
        // Same reference back proves the three replaceAll scans were skipped.
        assertSame(fragment, CompatibilityTransformer.patchCaveSkyholeClouds(fragment));

        // Case matters: "Skyhole" is not the literal any pattern requires.
        String capitalised = "float Skyhole;\nVolumetricClouds.rgb *= 1.0 - Skyhole;\n";
        assertSame(capitalised, CompatibilityTransformer.patchCaveSkyholeClouds(capitalised));
    }

    @Test
    void presentLiteralStillNeutralizesAllThreeSkyholeTerms() {
        String fragment = """
                VolumetricClouds.rgb *= 1.0 - skyhole;
                VolumetricClouds.a = mix(VolumetricClouds.a, 1.0, skyhole);
                float sky = isSky ? skyhole * caveDetection * caveFactor : 0.0;
                """;
        String expected = """
                VolumetricClouds.rgb *= 1.0;
                VolumetricClouds.a = mix(VolumetricClouds.a, 1.0, 0.0);
                float sky = isSky ? 0.0 : 0.0;
                """;
        assertEquals(expected, CompatibilityTransformer.patchCaveSkyholeClouds(fragment));

        // Spaced spellings the patterns accept are still neutralized.
        assertEquals("VolumetricClouds.rgb *= 1.0;",
                CompatibilityTransformer.patchCaveSkyholeClouds(
                        "VolumetricClouds.rgb  *=  1.0  -  skyhole ;"));
    }

    @Test
    void presentLiteralWithoutAPatternMatchIsLeftUntouched() {
        // Longer names and other uses of the word are not pattern matches.
        String fragment = """
                float skyholeFactor;
                VolumetricClouds.rgb *= 1.0 - skyholeFactor;
                VolumetricClouds.a = mix(VolumetricClouds.a, 1.0, skyhole * 0.5);
                float sky = isSky ? skyhole : 0.0;
                // skyhole mentioned in a comment only
                """;
        assertEquals(fragment, CompatibilityTransformer.patchCaveSkyholeClouds(fragment));
    }
}
