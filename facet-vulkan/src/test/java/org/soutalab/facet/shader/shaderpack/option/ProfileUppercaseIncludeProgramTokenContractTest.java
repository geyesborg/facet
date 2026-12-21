package org.soutalab.facet.shader.shaderpack.option;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * The {@code profile.} include and {@code !program.} disable tokens inside a
 * profile value are fixed known words: {@code PROFILE.High} used to warn as
 * an invalid pack option and drop the include, and {@code !PROGRAM.composite}
 * stored a phantom {@code PROGRAM.composite=false} option entry (counting
 * toward precedence) instead of disabling the program, while the
 * {@code PROFILE.High=} keys and boolean profile values around them already
 * fold case. Only the token folds; names keep their case.
 */
class ProfileUppercaseIncludeProgramTokenContractTest {

    private static Map<String, Profile> build(Map<String, List<String>> tree) {
        Map<String, Profile> profiles = new LinkedHashMap<>();
        ProfileSet.fromTree(tree, OptionSet.builder().build())
                .forEach(profiles::put);
        return profiles;
    }

    @Test
    void uppercaseIncludeTokenIncludesTheNamedProfile() {
        Map<String, List<String>> tree = new LinkedHashMap<>();
        tree.put("High", List.of("QUALITY=high"));
        tree.put("top", List.of("PROFILE.High", "Profile.High"));

        Map<String, Profile> profiles = build(tree);

        assertEquals(2, profiles.size());
        assertEquals("high", profiles.get("top").optionValues.get("QUALITY"));
    }

    @Test
    void uppercaseDisableTokenDisablesTheNamedProgram() {
        Map<String, List<String>> tree = new LinkedHashMap<>();
        tree.put("top", List.of("!PROGRAM.composite", "!Program.deferred"));

        Profile top = build(tree).get("top");

        assertEquals(List.of("composite", "deferred"), top.disabledPrograms);
        assertFalse(top.optionValues.containsKey("PROGRAM.composite"));
        assertEquals(0, top.precedence);
    }

    @Test
    void canonicalTokensAndGarbageAreUnchanged() {
        Map<String, List<String>> tree = new LinkedHashMap<>();
        tree.put("base", List.of("OPT_A=1"));
        tree.put("top", List.of("profile.base", "!program.shadow", "PROFILEX.base", "PROFILE.", "!PROGRAM."));

        Profile top = build(tree).get("top");

        assertEquals("1", top.optionValues.get("OPT_A"));
        assertEquals(List.of("shadow"), top.disabledPrograms);
        assertFalse(top.optionValues.containsKey("PROFILEX.base"));
    }
}
