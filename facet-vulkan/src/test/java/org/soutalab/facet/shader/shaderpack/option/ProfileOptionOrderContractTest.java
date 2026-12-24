package org.soutalab.facet.shader.shaderpack.option;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * Applying a profile writes its option values into the runtime's
 * insertion-ordered pending-overrides map in iteration order, so the order
 * a profile answers in is the order those overrides are saved in. The
 * builder stored the values in a {@code HashMap}, so that order came out
 * hash-bucket order instead of the order the pack declared them - while
 * {@code disabledPrograms} beside it already kept declaration order. The
 * built profile now answers in first-declared order, through includes as
 * well as direct declarations.
 */
class ProfileOptionOrderContractTest {

    // Declaration order chosen so hash-bucket order differs from it.
    private static final List<String> NAMES = List.of(
            "SHADOWS", "BLOOM", "WATER_REFLECTIONS", "CLOUDS", "FOG",
            "AMBIENT_OCCLUSION", "MOTION_BLUR", "DEPTH_OF_FIELD",
            "GODRAYS", "WAVING_LEAVES", "RAIN_PUDDLES", "LENS_FLARE");

    @Test
    void builtProfileAnswersInDeclarationOrder() {
        Profile.Builder builder = new Profile.Builder("High");
        for (String name : NAMES) {
            builder.option(name, "true");
        }
        Profile profile = builder.build();

        assertEquals(NAMES, List.copyOf(profile.optionValues.keySet()));
        assertEquals(NAMES.size(), profile.precedence);
        assertThrows(UnsupportedOperationException.class,
                () -> profile.optionValues.put("EXTRA", "true"));
    }

    @Test
    void includedOptionsKeepTheirOrderAndOverridesKeepFirstPosition() {
        Profile base = new Profile.Builder("Base")
                .option("SHADOWS", "false")
                .option("BLOOM", "false")
                .option("FOG", "false")
                .build();
        Profile top = new Profile.Builder("Top")
                .addAll(base)
                .option("CLOUDS", "true")
                .option("BLOOM", "true")
                .build();

        // The include's order leads, the new option follows, and the
        // overridden option keeps its first position with the new value.
        assertEquals(List.of("SHADOWS", "BLOOM", "FOG", "CLOUDS"),
                List.copyOf(top.optionValues.keySet()));
        assertEquals("true", top.optionValues.get("BLOOM"));
        assertEquals("false", top.optionValues.get("SHADOWS"));
    }
}
