package org.soutalab.facet.shader.shaderpack.option;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.shaderpack.include.AbsolutePackPath;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The {@code profile.} include, {@code !program.} disable and boolean
 * {@code true}/{@code false} spellings inside a profile are fixed ASCII
 * words recognised in any ASCII case, but they were matched with
 * {@code equalsIgnoreCase}/{@code regionMatches(ignoreCase)}, which also
 * fold Unicode case: a dotless-i {@code prof\u0131le.High} included and
 * {@code SHADOWS=fal\u017fe} applied, instead of warning and dropping like
 * any other mistyped token. ({@code !program.} and {@code true} have no
 * Unicode case fold; they move to the same ASCII-only match for parity,
 * and {@code tru\u0119} is plain garbage in both spellings.)
 */
class ProfileSetUnicodeCaseFoldContractTest {

    private static OptionSet options() {
        OptionSet.Builder builder = OptionSet.builder();
        OptionLocation location = new OptionLocation(
                AbsolutePackPath.fromAbsolutePath("/profile-set-unicode-case-fold-test"), 0);
        builder.addBooleanOption(location, new BooleanOption(OptionType.DEFINE, "SHADOWS", null, true));
        builder.addBooleanOption(location, new BooleanOption(OptionType.DEFINE, "BLOOM", null, false));
        return builder.build();
    }

    private static Map<String, Profile> build(Map<String, List<String>> tree) {
        Map<String, Profile> profiles = new LinkedHashMap<>();
        ProfileSet.fromTree(tree, options()).forEach(profiles::put);
        return profiles;
    }

    @Test
    void unicodeFoldIncludeTokenDrops() {
        Map<String, List<String>> tree = new LinkedHashMap<>();
        tree.put("High", List.of("QUALITY=high"));
        tree.put("top", List.of("prof\u0131le.High", "!prog\u017fam.composite"));

        Profile top = build(tree).get("top");

        assertFalse(top.optionValues.containsKey("QUALITY"), "dotless-i include must not include");
        assertTrue(top.disabledPrograms.isEmpty(), "mistyped disable must not disable");
    }

    @Test
    void unicodeFoldBooleanSpellingsDrop() {
        Map<String, List<String>> tree = new LinkedHashMap<>();
        tree.put("top", List.of("SHADOWS=fal\u017fe", "BLOOM=tru\u0119"));

        Profile top = build(tree).get("top");

        assertFalse(top.optionValues.containsKey("SHADOWS"));
        assertFalse(top.optionValues.containsKey("BLOOM"));
    }

    @Test
    void asciiSpellingsInAnyCaseAreUnchanged() {
        Map<String, List<String>> tree = new LinkedHashMap<>();
        tree.put("High", List.of("QUALITY=high"));
        tree.put("top", List.of("PROFILE.High", "!PROGRAM.composite", "SHADOWS=FALSE", "BLOOM=True"));

        Profile top = build(tree).get("top");

        assertEquals("high", top.optionValues.get("QUALITY"));
        assertEquals(List.of("composite"), top.disabledPrograms);
        assertEquals("false", top.optionValues.get("SHADOWS"));
        assertEquals("true", top.optionValues.get("BLOOM"));
    }
}
