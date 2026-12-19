package org.soutalab.facet.shader.shaderpack.option;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.shaderpack.include.AbsolutePackPath;
import org.soutalab.facet.shader.shaderpack.option.menu.OptionMenuProfileElement;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The bug-hunt-8 fix contract: slider options expose their [min max step]
 * range (BH8-1), profile application replaces instead of merging (BH8-3),
 * and the const-option allowlist covers every per-buffer name the directive
 * layer reads, indices 0-7 plus voxelDistance (BH8-4). BH8-2 (per-pack
 * override storage) is contracted on the forge side, where the config lives.
 */
class BugHunt8FixContractTest {

    // -- BH8-4 ---------------------------------------------------------------

    @Test
    void constOptionsForAllShadowColorBuffersAreDiscovered() {
        OptionAnnotatedSource source = new OptionAnnotatedSource(String.join("\n",
                "const bool shadowcolor2Mipmap = false;",
                "const bool shadowColor3Mipmap = true;",
                "const bool shadowcolor7Nearest = true;",
                "const bool shadowColor6Nearest = false;",
                "const bool shadowColor4MinMagNearest = false;",
                "const bool shadowHardwareFiltering5 = true;",
                "const bool shadowtex6Mipmap = true;",
                "const bool shadowtex2Nearest = false;",
                "const bool shadow5MinMagNearest = false;",
                "const float voxelDistance = 18.0; // [0.0 32.0 1.0]"));

        Set<String> booleanNames = source.getBooleanOptions().values().stream()
                .map(BooleanOption::getName)
                .collect(Collectors.toSet());
        assertEquals(Set.of(
                "shadowcolor2Mipmap", "shadowColor3Mipmap", "shadowcolor7Nearest",
                "shadowColor6Nearest", "shadowColor4MinMagNearest", "shadowHardwareFiltering5",
                "shadowtex6Mipmap", "shadowtex2Nearest", "shadow5MinMagNearest"), booleanNames);

        Set<String> stringNames = source.getStringOptions().values().stream()
                .map(StringOption::getName)
                .collect(Collectors.toSet());
        assertEquals(Set.of("voxelDistance"), stringNames);
    }

    @Test
    void constOptionsPastTheDirectiveLayersBufferCountStayRejected() {
        OptionAnnotatedSource source = new OptionAnnotatedSource(
                "const bool shadowcolor8Mipmap = false;");

        assertTrue(source.getBooleanOptions().isEmpty(),
                "index 8 is past the 8 buffers the directive layer reads");
        assertFalse(source.getDiagnostics().isEmpty(),
                "the rejection keeps its diagnostic instead of going silent");
    }

    // -- BH8-1 ---------------------------------------------------------------

    @Test
    void sliderRangeReadsTheBracketAndStepsThroughIt() {
        StringOption option = StringOption.create(OptionType.CONST, "CLOUD_QUALITY",
                "[0.0 2.0 0.25] quality", "0.5");

        StringOption.SliderRange range = option.sliderRange().orElseThrow(
                () -> new AssertionError("a [min max step] bracket must read as a slider range"));
        assertEquals(0.0, range.min());
        assertEquals(2.0, range.max());
        assertEquals(0.25, range.step());
        assertEquals("0.75", range.nextValue("0.5"));
        assertEquals("0.25", range.nextValue("0.0"));
        assertEquals("0.0", range.nextValue("2.0"), "stepping past the maximum wraps to the minimum");
        assertEquals("0.25", range.nextValue("not-a-number"),
                "an unparseable current value restarts from the minimum");
    }

    @Test
    void sliderRangeHandlesIntegerBracketsAndDefaultsInsideTheBracket() {
        StringOption integers = StringOption.create(OptionType.CONST, "RENDER_DISTANCE",
                "[0 100 5]", "50");
        StringOption.SliderRange range = integers.sliderRange().orElseThrow(
                () -> new AssertionError("an integer [min max step] bracket must read as a range"));
        assertEquals("55", range.nextValue("50"));
        assertEquals("0", range.nextValue("100"));

        StringOption defaultIsToken = StringOption.create(OptionType.CONST, "AMOUNT",
                "[0.0 1.0 0.5]", "1.0");
        StringOption.SliderRange tokenRange = defaultIsToken.sliderRange().orElseThrow(
                () -> new AssertionError("a default that is one of the tokens still leaves a range"));
        assertEquals("0.0", tokenRange.nextValue("1.0"));
        assertEquals("0.5", tokenRange.nextValue("0.0"));
    }

    @Test
    void plainValueListsAreNotSliderRanges() {
        StringOption words = StringOption.create(OptionType.DEFINE, "MODE",
                "[LOW MEDIUM HIGH]", "LOW");
        assertTrue(words.sliderRange().isEmpty(), "non-numeric tokens are a value list");

        StringOption degenerate = StringOption.create(OptionType.DEFINE, "LEVEL",
                "[0 1 2]", "2");
        assertTrue(degenerate.sliderRange().isEmpty(),
                "a step wider than the range is a value list, not a slider");
    }

    // -- BH8-3 ---------------------------------------------------------------

    private static OptionLocation testLocation() {
        return new OptionLocation(AbsolutePackPath.fromAbsolutePath("/bug-hunt-8-test"), 0);
    }

    private static OptionSet optionSet() {
        OptionSet.Builder builder = OptionSet.builder();
        builder.addBooleanOption(testLocation(),
                new BooleanOption(OptionType.DEFINE, "SHADOWS", null, true));
        builder.addStringOption(testLocation(),
                StringOption.create(OptionType.DEFINE, "QUALITY", "[LOW HIGH]", "LOW"));
        return builder.build();
    }

    @Test
    void applyingAProfileReplacesThePendingValuesItsProfileSetConstrains() {
        OptionSet options = optionSet();
        Profile profile = new Profile.Builder("Performance")
                .option("QUALITY", "HIGH")
                .option("NOT_AN_OPTION", "1")
                .build();
        // SHADOWS is constrained by another profile in the same set, so
        // switching to Performance must clear the previous profile's value.
        Profile shadowsOff = new Profile.Builder("NoShadows").option("SHADOWS", "false").build();
        java.util.LinkedHashMap<String, Profile> profiles = new java.util.LinkedHashMap<>();
        profiles.put(profile.name, profile);
        profiles.put(shadowsOff.name, shadowsOff);
        OptionMenuProfileElement element =
                new OptionMenuProfileElement(new ProfileSet(profiles),
                        options, new org.soutalab.facet.shader.shaderpack.option.values.MutableOptionValues(options, Map.of()));

        Map<String, String> pending = new HashMap<>();
        pending.put("SHADOWS", "false"); // constrained by the previous profile, not by this one
        pending.put("QUALITY", "LOW");   // a manual change this profile overrides

        element.applyProfile(profile, pending);

        assertEquals(Map.of("QUALITY", "HIGH"), pending,
                "options the new profile does not constrain return to their defaults,"
                        + " and names outside the option set are not carried into the overrides");
    }
}
