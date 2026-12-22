package org.soutalab.facet.shader.shaderpack.option;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.shaderpack.include.AbsolutePackPath;
import org.soutalab.facet.shader.shaderpack.option.values.MutableOptionValues;

/**
 * Profile matching ignored options the pack does not declare, but precedence
 * counted them: a profile constraining only stale/renamed option names
 * matched every value set at a precedence inflated by names nothing checks,
 * so it outranked a real profile and its {@code !program} disables applied.
 * Precedence now counts only constraints {@code matches()} actually checks.
 *
 * <p>Separately, a string profile value matched spelling-exact, so
 * {@code QUALITY=1} never matched the pack's own {@code 1.0} default and the
 * selector showed Custom forever. Like boolean profile values, a numeric
 * string value is canonicalised at parse to the one allowed spelling with
 * the same numeric value; exact spellings, non-allowed values, and ambiguous
 * allowed lists (both {@code 1} and {@code 1.0}) are stored as written.
 */
class ProfileMatchingContractTest {

    private static OptionSet options() {
        OptionSet.Builder builder = OptionSet.builder();
        OptionLocation location = new OptionLocation(AbsolutePackPath.fromAbsolutePath("/profile-matching-test"), 0);
        builder.addBooleanOption(location, new BooleanOption(OptionType.DEFINE, "BLOOM", null, false));
        builder.addStringOption(location, StringOption.create(OptionType.DEFINE, "QUALITY", "[0.5 1.0 2.0]", "1.0"));
        builder.addStringOption(location, StringOption.create(OptionType.DEFINE, "MODE", "[low high]", "low"));
        return builder.build();
    }

    private static Map<String, Profile> profiles(OptionSet options, Map<String, List<String>> tree) {
        Map<String, Profile> profiles = new LinkedHashMap<>();
        ProfileSet.fromTree(tree, options).forEach(profiles::put);
        return profiles;
    }

    private static Profile only(OptionSet options, List<String> entries) {
        Map<String, List<String>> tree = new LinkedHashMap<>();
        tree.put("p", entries);
        return profiles(options, tree).get("p");
    }

    @Test
    void staleOnlyProfileDoesNotOutrankARealOne() {
        OptionSet options = options();
        Map<String, List<String>> tree = new LinkedHashMap<>();
        tree.put("REAL", List.of("BLOOM=true"));
        tree.put("STALE", List.of("RENAMED_A=1", "RENAMED_B=2", "!RENAMED_C", "!program.composite"));
        ProfileSet set = ProfileSet.fromTree(tree, options);

        ProfileSet.ProfileResult result = set.scan(options,
                new MutableOptionValues(options, Map.of("BLOOM", "true")));

        assertTrue(result.current.isPresent());
        assertEquals("REAL", result.current.get().name);
        assertTrue(result.current.get().disabledPrograms.isEmpty(),
                "the stale profile's program disables must not apply");
    }

    @Test
    void precedenceCountsOnlyDeclaredConstraints() {
        OptionSet options = options();

        Profile staleOnly = only(options, List.of("RENAMED_A=1", "!RENAMED_B"));
        // Stored as written, as before; only the precedence stops counting them.
        assertEquals(2, staleOnly.optionValues.size());
        assertEquals(0, staleOnly.precedence);

        Profile mixed = only(options, List.of("BLOOM=true", "QUALITY=2.0", "RENAMED_A=1"));
        assertEquals(2, mixed.precedence);
    }

    @Test
    void numericSpellingCanonicalisesToTheAllowedSpelling() {
        OptionSet options = options();

        Profile profile = only(options, List.of("QUALITY=1"));
        assertEquals("1.0", profile.optionValues.get("QUALITY"));
        assertTrue(profile.matches(options, new MutableOptionValues(options, Map.of())),
                "QUALITY=1 matches the 1.0 default instead of showing Custom forever");

        assertEquals("2.0", only(options, List.of("QUALITY=2.00")).optionValues.get("QUALITY"));
        assertEquals("0.5", only(options, List.of("QUALITY=.5")).optionValues.get("QUALITY"));
        assertEquals("1.0", only(options, List.of("QUALITY:1e0")).optionValues.get("QUALITY"));
    }

    @Test
    void exactNonAllowedAndAmbiguousSpellingsAreUnchanged() {
        OptionSet options = options();

        // Exact allowed spelling stays, even though it is also numeric-equal to itself.
        assertEquals("2.0", only(options, List.of("QUALITY=2.0")).optionValues.get("QUALITY"));
        // A value outside the allowed list is the pack's to specify (OptiFine
        // behaviour, see MutableOptionValues); it is not rewritten.
        Profile outOfList = only(options, List.of("QUALITY=3"));
        assertEquals("3", outOfList.optionValues.get("QUALITY"));
        assertFalse(outOfList.matches(options, new MutableOptionValues(options, Map.of())));
        // Non-numeric values keep exact-spelling matching.
        assertEquals("HIGH", only(options, List.of("MODE=HIGH")).optionValues.get("MODE"));
        assertEquals("high", only(options, List.of("MODE=high")).optionValues.get("MODE"));

        // An allowed list holding both spellings distinguishes them; a third
        // spelling is ambiguous and stays as written.
        OptionSet.Builder builder = OptionSet.builder();
        OptionLocation location = new OptionLocation(AbsolutePackPath.fromAbsolutePath("/profile-matching-test"), 0);
        builder.addStringOption(location, StringOption.create(OptionType.DEFINE, "SCALE", "[1 1.0]", "1"));
        OptionSet ambiguous = builder.build();
        assertEquals("1.00", only(ambiguous, List.of("SCALE=1.00")).optionValues.get("SCALE"));
        assertEquals("1.0", only(ambiguous, List.of("SCALE=1.0")).optionValues.get("SCALE"));
    }
}
