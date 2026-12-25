package org.soutalab.facet.shader.transform;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Both patterns require a rare literal ({@code lViewPosM} for the
 * volumetric-cloud reference distance, {@code cloud_movement} for the
 * cloud-movement time), so a fragment without that literal cannot match
 * and must come back untouched - the same reference, proving the
 * full-source regex scan was skipped rather than run and missed. When the
 * literal is present the original pattern still decides, including for
 * longer identifiers that merely contain it.
 */
class CompatibilityTransformerAbsentLiteralScanContractTest {

    @Test
    void absentLiteralReturnsTheSameFragment() {
        String plain = "#version 330 core\nvoid main() { gl_FragColor = vec4(1.0); }\n";
        assertSame(plain, CompatibilityTransformer.patchVolumetricCloudReferenceDistance(plain));
        assertSame(plain, CompatibilityTransformer.patchCloudMovementTime(plain));

        String empty = "";
        assertSame(empty, CompatibilityTransformer.patchVolumetricCloudReferenceDistance(empty));
        assertSame(empty, CompatibilityTransformer.patchCloudMovementTime(empty));

        // Capitalised near-misses are not the literal the patterns require.
        String nearMiss = "float LViewPosM = 1.0; float Cloud_Movement = 2.0;\n";
        assertSame(nearMiss, CompatibilityTransformer.patchVolumetricCloudReferenceDistance(nearMiss));
        assertSame(nearMiss, CompatibilityTransformer.patchCloudMovementTime(nearMiss));
    }

    @Test
    void presentLiteralStillDecidedByTheOriginalPattern() {
        String reference = "void main() {\n"
            + "    float lViewPosM = length(viewPos) < maxdist ? length(viewPos) - 1.0 : 100000000.0;\n"
            + "}\n";
        String patchedReference =
            CompatibilityTransformer.patchVolumetricCloudReferenceDistance(reference);
        assertTrue(patchedReference.contains("length(viewPos) >= far - 1.0"), patchedReference);

        String cloud = "#version 330 core\nvoid main() {\n"
            + "    float cloud_movement = (worldTime + mod(worldDay, 100) * 24000) / 24 * Cloud_Speed;\n"
            + "}\n";
        String patchedCloud = CompatibilityTransformer.patchCloudMovementTime(cloud);
        assertTrue(patchedCloud.contains("iris_worldTimeSmooth + mod(worldDay,100)*24000.0"),
            patchedCloud);
        assertTrue(patchedCloud.contains("uniform float iris_worldTimeSmooth;"), patchedCloud);
    }

    @Test
    void longerIdentifierContainingTheLiteralIsUntouched() {
        String reference = "float lViewPosMine = length(viewPos) < maxdist"
            + " ? length(viewPos) - 1.0 : 100000000.0;\n";
        assertSame(reference,
            CompatibilityTransformer.patchVolumetricCloudReferenceDistance(reference));

        String cloud = "float cloud_movement2 = (worldTime + mod(worldDay, 100) * 24000)"
            + " / 24 * Cloud_Speed;\n";
        assertSame(cloud, CompatibilityTransformer.patchCloudMovementTime(cloud));
    }
}
