package org.soutalab.facet.shader.features;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/**
 * Flag names are ASCII: {@code getValue} folded Unicode case
 * ({@code equalsIgnoreCase} for the TESSELATION_SHADERS alias and
 * {@code toUpperCase(Locale.ROOT)} before {@code valueOf}), so a long-s or
 * dotless-i spelling canonicalised to a usable flag instead of reading
 * unrecognised. A mistyped required flag then loaded instead of refusing
 * like any other unrecognised spelling.
 */
class FeatureFlagsUnicodeCaseFoldContractTest {

    @Test
    void unicodeCaseFoldSpellingsAreUnknown() {
        assertEquals(FeatureFlags.UNKNOWN, FeatureFlags.getValue("COMPUTE_\u017fHADERS"));
        assertEquals(FeatureFlags.UNKNOWN, FeatureFlags.getValue("compute_\u017fhaders"));
        assertEquals(FeatureFlags.UNKNOWN, FeatureFlags.getValue("CUSTOM_\u0131MAGES"));
        assertEquals(FeatureFlags.UNKNOWN, FeatureFlags.getValue("TE\u017f\u017fELATION_\u017fHADERS"));
        assertEquals(FeatureFlags.UNKNOWN, FeatureFlags.getValue("TESSELLATION_\u017fHADERS"));
    }

    @Test
    void asciiSpellingsStillResolve() {
        assertEquals(FeatureFlags.COMPUTE_SHADERS, FeatureFlags.getValue("COMPUTE_SHADERS"));
        assertEquals(FeatureFlags.COMPUTE_SHADERS, FeatureFlags.getValue("compute_shaders"));
        assertEquals(FeatureFlags.COMPUTE_SHADERS, FeatureFlags.getValue("Compute_Shaders"));
        assertEquals(FeatureFlags.CUSTOM_IMAGES, FeatureFlags.getValue("custom_images"));
        assertEquals(FeatureFlags.TESSELLATION_SHADERS,
                FeatureFlags.getValue("TESSELLATION_SHADERS"));
        // The one-L alias spelling packs already use keeps resolving, any ASCII case.
        assertEquals(FeatureFlags.TESSELLATION_SHADERS,
                FeatureFlags.getValue("TESSELATION_SHADERS"));
        assertEquals(FeatureFlags.TESSELLATION_SHADERS,
                FeatureFlags.getValue("tesselation_shaders"));
    }

    @Test
    void unrecognisedSpellingsStayUnknown() {
        assertEquals(FeatureFlags.UNKNOWN, FeatureFlags.getValue(null));
        assertEquals(FeatureFlags.UNKNOWN, FeatureFlags.getValue(""));
        assertEquals(FeatureFlags.UNKNOWN, FeatureFlags.getValue("BOGUS_FLAG"));
        assertEquals(FeatureFlags.UNKNOWN, FeatureFlags.getValue(" COMPUTE_SHADERS"));
        assertEquals(FeatureFlags.UNKNOWN, FeatureFlags.getValue("COMPUTE_SHADERS\u2003"));
    }
}
