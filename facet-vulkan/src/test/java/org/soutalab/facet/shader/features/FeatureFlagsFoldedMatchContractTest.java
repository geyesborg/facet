package org.soutalab.facet.shader.features;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Locale;

import org.junit.jupiter.api.Test;

/**
 * Exact canonical spellings already resolved by switch; every other
 * spelling built an ASCII upper-case copy and went through
 * {@code valueOf} in a try/catch, so lower/mixed-case and alias
 * spellings paid the copy and unknown spellings also threw and caught
 * {@code IllegalArgumentException}. The fallback now matches the flag
 * names ASCII-case-insensitively directly; every spelling's outcome
 * is unchanged.
 */
class FeatureFlagsFoldedMatchContractTest {

    @Test
    void foldedSpellingsOfEveryFlagResolve() {
        for (FeatureFlags flag : FeatureFlags.values()) {
            String name = flag.name();
            assertEquals(flag, FeatureFlags.getValue(name), name);
            assertEquals(flag,
                    FeatureFlags.getValue(name.toLowerCase(Locale.ROOT)), name);
            // Mixed case: lower-case every second letter.
            StringBuilder mixed = new StringBuilder(name);
            for (int i = 1; i < mixed.length(); i += 2) {
                char c = mixed.charAt(i);
                if (c >= 'A' && c <= 'Z') {
                    mixed.setCharAt(i, (char) (c + ('a' - 'A')));
                }
            }
            assertEquals(flag, FeatureFlags.getValue(mixed.toString()), name);
        }
    }

    @Test
    void oneLAliasResolvesAnyAsciiCase() {
        assertEquals(FeatureFlags.TESSELLATION_SHADERS,
                FeatureFlags.getValue("TESSELATION_SHADERS"));
        assertEquals(FeatureFlags.TESSELLATION_SHADERS,
                FeatureFlags.getValue("tesselation_shaders"));
        assertEquals(FeatureFlags.TESSELLATION_SHADERS,
                FeatureFlags.getValue("Tesselation_Shaders"));
    }

    @Test
    void unknownPaddedAndUnicodeSpellingsStayUnknown() {
        assertEquals(FeatureFlags.UNKNOWN, FeatureFlags.getValue(null));
        assertEquals(FeatureFlags.UNKNOWN, FeatureFlags.getValue(""));
        assertEquals(FeatureFlags.UNKNOWN, FeatureFlags.getValue("BOGUS_FLAG"));
        assertEquals(FeatureFlags.UNKNOWN, FeatureFlags.getValue("bogus_flag"));
        assertEquals(FeatureFlags.UNKNOWN, FeatureFlags.getValue(" COMPUTE_SHADERS"));
        assertEquals(FeatureFlags.UNKNOWN, FeatureFlags.getValue("compute_shaders "));
        assertEquals(FeatureFlags.UNKNOWN, FeatureFlags.getValue("COMPUTE-SHADERS"));
        assertEquals(FeatureFlags.UNKNOWN, FeatureFlags.getValue("COMPUTE_\u017fHADERS"));
        assertEquals(FeatureFlags.UNKNOWN, FeatureFlags.getValue("custom_\u0131mages"));
        assertEquals(FeatureFlags.UNKNOWN, FeatureFlags.getValue("SSB0"));
    }

    @Test
    void sameLengthNearMissesStayUnknown() {
        assertEquals(FeatureFlags.UNKNOWN, FeatureFlags.getValue("ssbx"));
        assertEquals(FeatureFlags.UNKNOWN, FeatureFlags.getValue("custom_imagex"));
        assertEquals(FeatureFlags.UNKNOWN, FeatureFlags.getValue("can_disable_weathex"));
        assertEquals(FeatureFlags.UNKNOWN, FeatureFlags.getValue("entity_translucenx"));
    }

}
