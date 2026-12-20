package org.soutalab.facet.shader.shaderpack.option;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A diamond include graph (each profile includes the previous twice) is
 * legal, but re-parsing every route made its cost exponential in the
 * depth: a 26-line properties file hung pack load, and the disabled
 * program list doubled per level. A chain thousands deep recursed until
 * StackOverflowError escaped fromTree. Completed profiles are now parsed
 * once, disabled programs are deduped, and the profile walk is iterative,
 * so a deep acyclic chain builds instead of being skipped.
 */
class ProfileIncludeCostContractTest {

    private static Map<String, Profile> build(Map<String, List<String>> tree) {
        Map<String, Profile> profiles = new LinkedHashMap<>();
        ProfileSet.fromTree(tree, OptionSet.builder().build())
                .forEach(profiles::put);
        return profiles;
    }

    @Test
    void diamondIncludeGraphParsesOncePerProfile() {
        Map<String, List<String>> tree = new LinkedHashMap<>();
        tree.put("p0", List.of("OPT_A=1", "!program.composite"));
        for (int i = 1; i <= 25; i++) {
            tree.put("p" + i, List.of("profile.p" + (i - 1), "profile.p" + (i - 1)));
        }

        Map<String, Profile> profiles = build(tree);

        assertEquals(26, profiles.size());
        assertEquals("1", profiles.get("p25").optionValues.get("OPT_A"));
        assertEquals(List.of("composite"), profiles.get("p25").disabledPrograms,
                "the same disabled program arriving by two routes is listed once");
    }

    @Test
    void overrideOrderSurvivesMemoization() {
        Map<String, List<String>> tree = new LinkedHashMap<>();
        tree.put("base", List.of("OPT_A=base", "OPT_B=base"));
        tree.put("left", List.of("profile.base", "OPT_A=left"));
        tree.put("right", List.of("profile.base", "OPT_A=right"));
        tree.put("top", List.of("profile.left", "profile.right", "OPT_B=top"));

        Profile top = build(tree).get("top");

        assertEquals("right", top.optionValues.get("OPT_A"),
                "the later include still wins over the earlier one");
        assertEquals("top", top.optionValues.get("OPT_B"),
                "the profile's own entry still wins over its includes");
    }

    @Test
    void deepIncludeChainBuildsInsteadOfOverflowing() {
        // Deepest first, so the first parse walks the whole chain.
        Map<String, List<String>> tree = new LinkedHashMap<>();
        for (int i = 999; i >= 1; i--) {
            tree.put("p" + i, List.of("profile.p" + (i - 1)));
        }
        tree.put("p0", List.of("OPT_A=1"));

        Map<String, Profile>[] holder = new Map[1];
        assertDoesNotThrow(() -> holder[0] = build(tree));

        assertTrue(holder[0].containsKey("p0"), "the leaf end of the chain still builds");
        assertTrue(holder[0].containsKey("p999"),
                "the deep end builds iteratively, not a StackOverflowError");
        assertEquals("1", holder[0].get("p999").optionValues.get("OPT_A"));
    }
}
