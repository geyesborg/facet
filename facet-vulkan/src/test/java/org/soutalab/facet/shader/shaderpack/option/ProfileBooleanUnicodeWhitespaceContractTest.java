package org.soutalab.facet.shader.shaderpack.option;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.shaderpack.include.AbsolutePackPath;

/**
 * A boolean profile value was stripped with {@code String.strip}, which
 * also removes Unicode whitespace and the FS-GS-RS-US controls, so
 * {@code BLOOM=<em space>true} and {@code SHADOWS=<ideographic space>0}
 * landed as the canonical booleans even though properties whitespace
 * is ASCII. Only ASCII whitespace is stripped now; Unicode/control
 * padding warns and drops like garbage, and canonical, case-folded and
 * trailing-space forms are unchanged.
 */
class ProfileBooleanUnicodeWhitespaceContractTest {

    private static OptionSet options() {
        OptionSet.Builder builder = OptionSet.builder();
        OptionLocation location = new OptionLocation(AbsolutePackPath.fromAbsolutePath("/profile-boolean-unicode-test"), 0);
        builder.addBooleanOption(location, new BooleanOption(OptionType.DEFINE, "SHADOWS", null, true));
        builder.addBooleanOption(location, new BooleanOption(OptionType.DEFINE, "BLOOM", null, false));
        return builder.build();
    }

    private static Profile only(String entry) {
        Map<String, List<String>> tree = new LinkedHashMap<>();
        tree.put("p", List.of(entry));
        ProfileSet set = ProfileSet.fromTree(tree, options());
        Profile[] profile = new Profile[1];
        set.forEach((name, p) -> profile[0] = p);
        return profile[0];
    }

    @Test
    void unicodePaddedBooleanValuesAreDropped() {
        assertFalse(only("BLOOM=\u2003true").optionValues.containsKey("BLOOM"),
                "em-space padded true stores nothing");
        assertFalse(only("SHADOWS=\u30000\u2028").optionValues.containsKey("SHADOWS"),
                "ideographic/line-separator padded 0 stores nothing");
        assertFalse(only("BLOOM:\u20291").optionValues.containsKey("BLOOM"),
                "paragraph-separator padded 1 stores nothing");
        assertFalse(only("SHADOWS=false\u2003").optionValues.containsKey("SHADOWS"),
                "em-space trailing false stores nothing");
    }

    @Test
    void controlPaddedBooleanValuesAreDropped() {
        assertFalse(only("SHADOWS=\u001cfalse").optionValues.containsKey("SHADOWS"),
                "FS padded false stores nothing");
        assertFalse(only("BLOOM=\u001dtrue").optionValues.containsKey("BLOOM"),
                "GS padded true stores nothing");
        assertFalse(only("SHADOWS=0\u001f").optionValues.containsKey("SHADOWS"),
                "US trailing 0 stores nothing");
    }

    @Test
    void canonicalFormsUnchanged() {
        assertEquals("true", only("BLOOM=TRUE ").optionValues.get("BLOOM"));
        assertEquals("false", only("SHADOWS=false\u000b").optionValues.get("SHADOWS"));
        assertEquals("true", only("BLOOM=\t1").optionValues.get("BLOOM"));
        assertEquals("false", only("SHADOWS:0").optionValues.get("SHADOWS"));
        assertFalse(only("BLOOM=maybe").optionValues.containsKey("BLOOM"),
                "garbage still warns and drops");
        // A non-boolean entry keeps its raw value, padding included.
        assertEquals("\u2003high", only("QUALITY=\u2003high").optionValues.get("QUALITY"));
    }
}
