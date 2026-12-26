package org.soutalab.facet.shader.features;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.util.Locale;
import org.junit.jupiter.api.Test;

/**
 * {@code getHumanReadableName} cut a replaced copy and a lower-cased
 * copy of the flag name before title-casing it into a builder. Flag
 * names are fixed ASCII constants, so the title-case form is now built
 * in one pass over {@code name()}; every flag's readable name is
 * unchanged, including {@code SSBO} reading {@code Ssbo}.
 */
class FeatureFlagsHumanReadableNameContractTest {

    /** Mirror oracle of the old replace + lower-case + title-case form. */
    private static String oldForm(String name) {
        String lower = name.replace('_', ' ').toLowerCase(Locale.ROOT);
        StringBuilder out = new StringBuilder(lower.length());
        boolean cap = true;
        for (int i = 0; i < lower.length(); i++) {
            char c = lower.charAt(i);
            if (c == ' ') {
                cap = true;
                out.append(c);
            } else if (cap) {
                out.append(Character.toUpperCase(c));
                cap = false;
            } else {
                out.append(c);
            }
        }
        return out.toString();
    }

    @Test
    void everyFlagMatchesOldForm() {
        for (FeatureFlags flag : FeatureFlags.values()) {
            assertEquals(oldForm(flag.name()), flag.getHumanReadableName(), flag.name());
        }
    }

    @Test
    void readableNamesAreExact() {
        assertEquals("Separate Hardware Samplers",
                FeatureFlags.SEPARATE_HARDWARE_SAMPLERS.getHumanReadableName());
        assertEquals("Per Buffer Blending", FeatureFlags.PER_BUFFER_BLENDING.getHumanReadableName());
        assertEquals("Compute Shaders", FeatureFlags.COMPUTE_SHADERS.getHumanReadableName());
        assertEquals("Entity Translucent", FeatureFlags.ENTITY_TRANSLUCENT.getHumanReadableName());
        assertEquals("Block Emission Attribute",
                FeatureFlags.BLOCK_EMISSION_ATTRIBUTE.getHumanReadableName());
        assertEquals("Custom Images", FeatureFlags.CUSTOM_IMAGES.getHumanReadableName());
        assertEquals("Ssbo", FeatureFlags.SSBO.getHumanReadableName());
        assertEquals("Higher Shadowcolor", FeatureFlags.HIGHER_SHADOWCOLOR.getHumanReadableName());
        assertEquals("Tessellation Shaders", FeatureFlags.TESSELLATION_SHADERS.getHumanReadableName());
        assertEquals("Reversed Culling", FeatureFlags.REVERSED_CULLING.getHumanReadableName());
        assertEquals("Can Disable Weather", FeatureFlags.CAN_DISABLE_WEATHER.getHumanReadableName());
        assertEquals("Unknown", FeatureFlags.UNKNOWN.getHumanReadableName());
    }

    @Test
    void noUnderscoresRemain() {
        for (FeatureFlags flag : FeatureFlags.values()) {
            assertFalse(flag.getHumanReadableName().contains("_"), flag.name());
        }
    }
}
