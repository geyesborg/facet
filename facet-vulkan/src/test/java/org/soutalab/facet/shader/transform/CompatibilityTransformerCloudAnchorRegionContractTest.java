package org.soutalab.facet.shader.transform;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Second-round perf seat 198 (#1822): the two cloud patches ran a
 * full-source regex {@code find()} on every fragment mentioning
 * {@code lViewPosM} or {@code cloud_movement}, and the replace loop then
 * rescanned the rest of the fragment for later matches. Both patterns
 * open with {@code float\s+<name>}, so the matcher now jumps between name
 * occurrences, walks back over the whitespace to {@code float}, and lets
 * the original pattern decide at that candidate start. The original
 * patterns still decide every ruling, so near-miss spellings stay
 * untouched exactly as before.
 */
class CompatibilityTransformerCloudAnchorRegionContractTest {

    private static final String VLC =
        "float lViewPosM = length(viewPos) < maxdist ? length(viewPos) - 1.0 : 100000000.0;\n";
    private static final String CMT =
        "float cloud_movement = (worldTime + mod(worldDay, 100) * 24000) / 24 * Cloud_Speed;\n";

    @Test
    void absentNamesReturnTheSameFragment() {
        String fragment = "uniform float sky;\nvoid main() { gl_FragColor = vec4(1.0); }\n";
        assertSame(fragment,
            CompatibilityTransformer.patchVolumetricCloudReferenceDistance(fragment));
        assertSame(fragment, CompatibilityTransformer.patchCloudMovementTime(fragment));
    }

    @Test
    void mentionsWithoutAPatternMatchReturnTheSameFragment() {
        // Names present but every form is a near miss: a plain declaration,
        // an assignment with no float, a longer name, and a non-breaking
        // space the pattern's \s does not accept.
        String vlc = "float lViewPosM = 1.0;\nlViewPosM = 2.0;\nfloat lViewPosMExtra = 3.0;\n"
            + "float\u00a0lViewPosM = length(viewPos) < maxdist"
            + " ? length(viewPos) - 1.0 : 100000000.0;\n";
        assertSame(vlc, CompatibilityTransformer.patchVolumetricCloudReferenceDistance(vlc));
        String cmt = "float cloud_movement = 1.0;\ncloud_movement = 2.0;\n";
        assertSame(cmt, CompatibilityTransformer.patchCloudMovementTime(cmt));
    }

    @Test
    void matchesAfterNearMissesStillPatch() {
        String vlc = "float lViewPosM = 1.0;\n" + VLC;
        String patched = CompatibilityTransformer.patchVolumetricCloudReferenceDistance(vlc);
        assertTrue(patched.startsWith("float lViewPosM = 1.0;\n"), patched);
        assertTrue(patched.contains("length(viewPos) >= far - 1.0"), patched);

        String cmt = "uniform float iris_worldTimeSmooth;\nfloat cloud_movement = 1.0;\n" + CMT;
        assertEquals("uniform float iris_worldTimeSmooth;\nfloat cloud_movement = 1.0;\n"
                + "float cloud_movement = (iris_worldTimeSmooth"
                + " + mod(worldDay,100)*24000.0) / 24.0 * Cloud_Speed;\n",
            CompatibilityTransformer.patchCloudMovementTime(cmt));
    }

    @Test
    void everyMatchIsReplacedNotJustTheFirst() {
        String vlc = VLC + "float lViewPosM = length(FragPosition) < maxdist"
            + " ? length(FragPosition) - 1.0 : 100000000.0;\n";
        String patched = CompatibilityTransformer.patchVolumetricCloudReferenceDistance(vlc);
        // Both matches take the first match's position name, exactly as the
        // old matcher loop applied the one replacement.
        assertEquals(2, patched.split(">= far - 1.0", -1).length - 1, patched);
        assertTrue(!patched.contains("FragPosition"), patched);

        String cmt = "uniform float iris_worldTimeSmooth;\n" + CMT
            + "float cloud_movement = (worldTimeSmooth + mod(worldDay,100)*24000.0)"
            + " / 24.0 * Cloud_Speed;\n";
        String patchedCmt = CompatibilityTransformer.patchCloudMovementTime(cmt);
        assertEquals(2, patchedCmt.split("iris_worldTimeSmooth \\+ mod", -1).length - 1,
            patchedCmt);
    }

    @Test
    void gluedAndDoubledFloatPrefixesStillMatchAsBefore() {
        // The patterns have no word-boundary guard, so a longer word ending
        // in float, or a doubled float, still patches exactly as find()
        // did.
        String glued = CompatibilityTransformer.patchVolumetricCloudReferenceDistance(
            "x" + VLC);
        assertTrue(glued.startsWith("xfloat lViewPosM = length(viewPos) >= far"), glued);
        String doubled = CompatibilityTransformer.patchVolumetricCloudReferenceDistance(
            "float " + VLC);
        assertTrue(doubled.startsWith("float float lViewPosM = length(viewPos) >= far"),
            doubled);
    }

    @Test
    void whitespaceFormsBetweenFloatAndNameStillMatch() {
        String vlc = "float\n\tlViewPosM = length(viewPos) < maxdist"
            + " ? length(viewPos) - 1.0 : 100000000.0;\n";
        String patched = CompatibilityTransformer.patchVolumetricCloudReferenceDistance(vlc);
        assertTrue(patched.contains(">= far - 1.0"), patched);
    }
}
