package org.soutalab.facet.shader.features;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/**
 * {@code getValue} built an ASCII upper-case copy of every flag name
 * before {@code valueOf}, though packs write the canonical upper-case
 * spellings exactly. Exact spellings now resolve first; lower/mixed
 * case, the one-L alias, unknown and Unicode spellings fall through
 * to the folded lookup and resolve exactly as before.
 */
class FeatureFlagsExactSpellingContractTest {

    @Test
    void exactCanonicalSpellingsResolve() {
        for (FeatureFlags flag : FeatureFlags.values()) {
            assertEquals(flag, FeatureFlags.getValue(flag.name()), flag.name());
        }
    }

    @Test
    void foldedSpellingsStillResolve() {
        assertEquals(FeatureFlags.COMPUTE_SHADERS, FeatureFlags.getValue("compute_shaders"));
        assertEquals(FeatureFlags.COMPUTE_SHADERS, FeatureFlags.getValue("Compute_Shaders"));
        assertEquals(FeatureFlags.CUSTOM_IMAGES, FeatureFlags.getValue("custom_images"));
        assertEquals(FeatureFlags.SSBO, FeatureFlags.getValue("ssbo"));
        assertEquals(FeatureFlags.UNKNOWN, FeatureFlags.getValue("unknown"));
    }

    @Test
    void oneLAliasStillResolvesAnyAsciiCase() {
        assertEquals(FeatureFlags.TESSELLATION_SHADERS,
                FeatureFlags.getValue("TESSELATION_SHADERS"));
        assertEquals(FeatureFlags.TESSELLATION_SHADERS,
                FeatureFlags.getValue("tesselation_shaders"));
        assertEquals(FeatureFlags.TESSELLATION_SHADERS,
                FeatureFlags.getValue("Tesselation_Shaders"));
    }

    @Test
    void unicodeAndUnknownSpellingsStayUnknown() {
        assertEquals(FeatureFlags.UNKNOWN, FeatureFlags.getValue(null));
        assertEquals(FeatureFlags.UNKNOWN, FeatureFlags.getValue(""));
        assertEquals(FeatureFlags.UNKNOWN, FeatureFlags.getValue("BOGUS_FLAG"));
        assertEquals(FeatureFlags.UNKNOWN, FeatureFlags.getValue("COMPUTE_\u017fHADERS"));
        assertEquals(FeatureFlags.UNKNOWN, FeatureFlags.getValue("CUSTOM_\u0131MAGES"));
        assertEquals(FeatureFlags.UNKNOWN, FeatureFlags.getValue(" COMPUTE_SHADERS"));
        assertEquals(FeatureFlags.UNKNOWN, FeatureFlags.getValue("COMPUTE_SHADERS\u2003"));
        assertEquals(FeatureFlags.UNKNOWN, FeatureFlags.getValue("COMPUTE-SHADERS"));
    }
}
