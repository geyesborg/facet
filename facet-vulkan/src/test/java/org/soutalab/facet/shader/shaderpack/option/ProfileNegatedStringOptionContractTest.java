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
 * The {@code !} profile form negates a boolean option. Applied to a declared
 * string option ({@code !QUALITY}) it stored {@code QUALITY=false}:
 * precedence counted it, {@code matches()} compared the string value against
 * "false", and applying the profile wrote false into the pending values. It
 * must warn and drop, like a bare string-option token; boolean and
 * undeclared names are stored as written (an undeclared name no longer
 * counts toward precedence; see ProfileMatchingContractTest).
 */
class ProfileNegatedStringOptionContractTest {

    private static OptionSet options() {
        OptionSet.Builder builder = OptionSet.builder();
        OptionLocation location = new OptionLocation(AbsolutePackPath.fromAbsolutePath("/profile-negated-string-test"), 0);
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
        return profile[0];
    }

    @Test
    void negatedStringOptionStoresNothing() {
        Profile profile = only(List.of("!QUALITY", "BLOOM"));
        assertNotNull(profile);
        assertFalse(profile.optionValues.containsKey("QUALITY"));
        assertEquals("true", profile.optionValues.get("BLOOM"));
        assertEquals(1, profile.precedence);
    }

    @Test
    void negatedBooleanAndUndeclaredNamesAreUnchanged() {
        Profile profile = only(List.of("!BLOOM", "!UNDECLARED", "QUALITY=2"));
        assertNotNull(profile);
        assertEquals("false", profile.optionValues.get("BLOOM"));
        assertEquals("false", profile.optionValues.get("UNDECLARED"));
        assertEquals("2", profile.optionValues.get("QUALITY"));
        assertEquals(2, profile.precedence);
    }
}
