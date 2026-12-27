package org.soutalab.facet.shader.shaderpack.option;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.shaderpack.include.AbsolutePackPath;

/**
 * Parsing a profile token cut the negated name out twice
 * ({@code substring(1)} for the string-option lookup and again for the
 * store) and scanned value tokens twice per separator
 * ({@code contains("=")} then {@code indexOf("=")}, likewise ":").
 * The name is now cut once and each separator is found with a single
 * {@code indexOf(char)} scan. Rulings are unchanged: a negated string
 * option warns and drops, "=" still wins over ":" wherever each
 * appears, empty names drop, and bare boolean / unknown tokens keep
 * their handling.
 */
class ProfileSetTokenScanContractTest {

    private static OptionSet options() {
        OptionSet.Builder builder = OptionSet.builder();
        OptionLocation location = new OptionLocation(AbsolutePackPath.fromAbsolutePath("/profile-token-scan-test"), 0);
        builder.addBooleanOption(location, new BooleanOption(OptionType.DEFINE, "BLOOM", null, false));
        builder.addStringOption(location, StringOption.create(OptionType.DEFINE, "QUALITY", "[1 2 3]", "1"));
        return builder.build();
    }

    private static Profile only(List<String> entries) {
        Map<String, List<String>> tree = new LinkedHashMap<>();
        tree.put("p", entries);
        ProfileSet set = ProfileSet.fromTree(tree, options());
        Profile[] profile = new Profile[1];
        set.forEach((name, p) -> profile[0] = p);
        assertNotNull(profile[0]);
        return profile[0];
    }

    @Test
    void negatedNamesKeepTheirRulings() {
        Profile profile = only(List.of("!BLOOM", "!QUALITY", "!UNDECLARED"));
        assertEquals("false", profile.optionValues.get("BLOOM"));
        assertFalse(profile.optionValues.containsKey("QUALITY"));
        assertEquals("false", profile.optionValues.get("UNDECLARED"));
    }

    @Test
    void equalsAndColonValuesAreUnchanged() {
        assertEquals("2", only(List.of("QUALITY=2")).optionValues.get("QUALITY"));
        assertEquals("3", only(List.of("QUALITY:3")).optionValues.get("QUALITY"));
        assertEquals("true", only(List.of("BLOOM=true")).optionValues.get("BLOOM"));
        assertEquals("false", only(List.of("BLOOM:0")).optionValues.get("BLOOM"));
    }

    @Test
    void equalsStillWinsOverColonWhereverEachAppears() {
        // Colon first in the token, but "=" is the separator, so the
        // stored name keeps the colon exactly as before.
        Profile colonFirst = only(List.of("QUALITY:2=3"));
        assertEquals("3", colonFirst.optionValues.get("QUALITY:2"));
        assertFalse(colonFirst.optionValues.containsKey("QUALITY"));
        // Equals first: the colon stays in the value.
        Profile equalsFirst = only(List.of("QUALITY=2:3"));
        assertEquals("2:3", equalsFirst.optionValues.get("QUALITY"));
    }

    @Test
    void emptyNamesAndBareTokensAreUnchanged() {
        Profile profile = only(List.of("=2", ":3", "BLOOM", "UNKNOWN"));
        assertEquals(Map.of("BLOOM", "true"), profile.optionValues);
    }
}
