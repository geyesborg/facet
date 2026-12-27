package org.soutalab.facet.shader.transform;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Perf seat 427 (#1822): once {@code patchVolumetricCloudReferenceDistance}
 * found the reference-distance line and a {@code depthtex0} declaration, it
 * ran six regex finds over the whole fragment for the three auxiliary
 * depth samplers, even when none of their names appeared. Each
 * declaration pattern requires the sampler's own name as a literal, so
 * that name now guards its two scans; when the name is present the
 * original declaration and usage patterns still decide, in the original
 * order, including the voxy usage spellings.
 */
class CompatibilityTransformerAuxiliaryDepthGuardContractTest {

    private static final String REFERENCE =
            "float lViewPosM = length(viewPos) < maxdist ? length(viewPos) - 1.0 : 100000000.0;\n";

    private static String patch(String declarationsAndUses) {
        return CompatibilityTransformer.patchVolumetricCloudReferenceDistance(
                declarationsAndUses + REFERENCE);
    }

    @Test
    void noAuxiliarySamplerFoldsOnlyDepthtex0() {
        String patched = patch("uniform sampler2D depthtex0;\n");
        assertTrue(patched.contains("texelFetch(depthtex0, _irisCloudTexel, 0)"), patched);
        assertFalse(patched.contains("depthtex1"), patched);
        assertFalse(patched.contains("dhDepthTex"), patched);
    }

    @Test
    void declaredAndFetchedSamplersFoldInOrder() {
        String patched = patch("""
                uniform sampler2D depthtex0;
                uniform sampler2D depthtex1;
                uniform sampler2D dhDepthTex;
                uniform sampler2D dhDepthTex1;
                float a = texelFetch(depthtex1, ivec2(0), 0).x;
                float b = texelFetch(dhDepthTex, ivec2(0), 0).x;
                float c = texelFetch(dhDepthTex1, ivec2(0), 0).x;
                """);
        int first = patched.indexOf("texelFetch(depthtex1, _irisCloudTexel, 0)");
        int second = patched.indexOf("texelFetch(dhDepthTex, _irisCloudTexel, 0)");
        int third = patched.indexOf("texelFetch(dhDepthTex1, _irisCloudTexel, 0)");
        assertTrue(first >= 0 && second > first && third > second, patched);
    }

    @Test
    void voxyUsageSpellingsStillFold() {
        String patched = patch("""
                uniform sampler2D depthtex0;
                uniform sampler2D dhDepthTex;
                uniform sampler2D dhDepthTex1;
                float b = texelFetch2D(dhVoxyDepthTex, ivec2(0), 0).x;
                float c = texelFetch(dhVoxyDepthTex1, ivec2(0), 0).x;
                """);
        assertTrue(patched.contains("texelFetch(dhDepthTex, _irisCloudTexel, 0)"), patched);
        assertTrue(patched.contains("texelFetch(dhDepthTex1, _irisCloudTexel, 0)"), patched);
    }

    @Test
    void declaredButNotFetchedOrFetchedButNotDeclaredDoesNotFold() {
        String declaredOnly = patch("""
                uniform sampler2D depthtex0;
                uniform sampler2D depthtex1;
                uniform sampler2D dhDepthTex;
                """);
        assertFalse(declaredOnly.contains("texelFetch(depthtex1, _irisCloudTexel, 0)"),
                declaredOnly);
        assertFalse(declaredOnly.contains("texelFetch(dhDepthTex, _irisCloudTexel, 0)"),
                declaredOnly);

        String fetchedOnly = patch("""
                uniform sampler2D depthtex0;
                float a = texelFetch(depthtex1, ivec2(0), 0).x;
                float b = texelFetch(dhVoxyDepthTex, ivec2(0), 0).x;
                """);
        assertFalse(fetchedOnly.contains("texelFetch(depthtex1, _irisCloudTexel, 0)"),
                fetchedOnly);
        assertFalse(fetchedOnly.contains("texelFetch(dhDepthTex, _irisCloudTexel, 0)"),
                fetchedOnly);
    }

    @Test
    void noDepthtex0DeclarationKeepsThePlainReplacement() {
        String fragment = "uniform sampler2D depthtex1;\n"
                + "float a = texelFetch(depthtex1, ivec2(0), 0).x;\n" + REFERENCE;
        String patched = CompatibilityTransformer.patchVolumetricCloudReferenceDistance(fragment);
        assertTrue(patched.contains("length(viewPos) >= far - 1.0"), patched);
        assertFalse(patched.contains("_irisCloudDepth"), patched);

        // The declaration pattern has no word boundary, so a longer name
        // starting with depthtex0 still counts, exactly as before the guard.
        String longer = "uniform sampler2D depthtex0Extra;\n" + REFERENCE;
        String patchedLonger =
                CompatibilityTransformer.patchVolumetricCloudReferenceDistance(longer);
        assertTrue(patchedLonger.contains("_irisCloudDepth"), patchedLonger);
    }

    @Test
    void fragPositionSpellingStillPatches() {
        String fragment = "uniform sampler2D depthtex0;\n"
                + "float lViewPosM = length(FragPosition) < maxdist"
                + " ? length(FragPosition) - 1.0 : 100000000.0;\n";
        String patched = CompatibilityTransformer.patchVolumetricCloudReferenceDistance(fragment);
        assertTrue(patched.contains("length(FragPosition) < maxdist"), patched);
        assertEquals(patched.indexOf("length(viewPos)"), -1, patched);
    }
}
