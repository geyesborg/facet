package org.soutalab.facet.shader.transform;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * Contract for splicing the cloud patches in from the match the caller
 * already found: {@code patchCloudMovementTime} and
 * {@code patchVolumetricCloudReferenceDistance} must keep the old
 * find-then-{@code replaceAll} rulings exactly - every match replaced,
 * later reference-distance matches taking the first match's position
 * name, text outside the matches copied verbatim, and a fragment with
 * no match returned as the same string.
 */
class CompatibilityTransformerFoundMatchSpliceContractTest {

    private static final String CLOUD =
            "float cloud_movement = (worldTime + mod(worldDay, 100) * 24000) / 24 * Cloud_Speed;";
    private static final String CLOUD_PATCHED =
            "float cloud_movement = (iris_worldTimeSmooth + mod(worldDay,100)*24000.0) / 24.0 * Cloud_Speed;";
    private static final String REF_VIEW =
            "float lViewPosM = length(viewPos) < maxdist ? length(viewPos) - 1.0 : 100000000.0;";
    private static final String REF_FRAG =
            "float lViewPosM = length(FragPosition) < maxdist ? length(FragPosition) - 1.0 : 100000000.0;";

    @Test
    void cloudMovementEveryMatchReplacedFromTheFoundMatch() {
        // The uniform is already declared, so only the splice runs; both
        // spellings are replaced and the $/\ text outside them is verbatim.
        String fragment = "uniform float iris_worldTimeSmooth;\n// $1 \\\n" + CLOUD
                + "\nfloat  cloud_movement\t=\n( worldTimeSmooth + mod( worldDay , 100 )"
                + " * 24000.0 ) / 24.0 * Cloud_Speed ;\n// tail $ \\";
        assertEquals("uniform float iris_worldTimeSmooth;\n// $1 \\\n" + CLOUD_PATCHED
                        + "\n" + CLOUD_PATCHED + "\n// tail $ \\",
                CompatibilityTransformer.patchCloudMovementTime(fragment));
    }

    @Test
    void cloudMovementNoMatchReturnsSameString() {
        String absent = "#version 330 core\nvoid main() {}\n";
        assertSame(absent, CompatibilityTransformer.patchCloudMovementTime(absent));
        String presentButNotMatching = "float cloud_movement = 1.0;\n";
        assertSame(presentButNotMatching,
                CompatibilityTransformer.patchCloudMovementTime(presentButNotMatching));
    }

    @Test
    void referenceDistanceLaterMatchesTakeFirstPositionName() {
        // The old replaceAll applied the replacement built from the first
        // match's group to every match, so the FragPosition match below
        // is rewritten with viewPos exactly as before.
        String patched = CompatibilityTransformer
                .patchVolumetricCloudReferenceDistance(REF_VIEW + "\n" + REF_FRAG + "\n");
        String replacement = "float lViewPosM = length(viewPos) >= far - 1.0 ? 100000000.0\n"
                + "    : length(viewPos) < maxdist ? length(viewPos) - 1.0 : 100000000.0;\n";
        assertEquals(replacement + "\n" + replacement + "\n", patched);
    }

    @Test
    void referenceDistanceNoMatchReturnsSameString() {
        String absent = "#version 330 core\nvoid main() {}\n";
        assertSame(absent,
                CompatibilityTransformer.patchVolumetricCloudReferenceDistance(absent));
        String presentButNotMatching =
                "float lViewPosM = length(other) < maxdist ? length(other) - 1.0 : 100000000.0;\n";
        assertSame(presentButNotMatching, CompatibilityTransformer
                .patchVolumetricCloudReferenceDistance(presentButNotMatching));
    }
}
