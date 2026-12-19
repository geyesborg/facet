package org.soutalab.facet.shader.shaderpack.option;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

/**
 * One profile whose include is missing or cyclic used to throw out of
 * {@code ProfileSet.fromTree} and abort the whole pack, even when that profile was
 * never selected. Only the profile that cannot be built is skipped (and logged); a
 * profile that includes a skipped one fails the same way and is skipped too.
 */
class ProfileIncludeFailureContractTest {

    private static List<String> names(Map<String, List<String>> tree) {
        ProfileSet[] holder = new ProfileSet[1];
        assertDoesNotThrow(() -> holder[0] = ProfileSet.fromTree(tree, OptionSet.builder().build()));
        List<String> names = new ArrayList<>();
        holder[0].forEach((name, profile) -> names.add(name));
        return names;
    }

    @Test
    void badProfilesAreSkippedAndTheGoodOneSurvives() {
        Map<String, List<String>> tree = new LinkedHashMap<>();
        tree.put("GOOD", List.of("OPT_A=1"));
        tree.put("MISSING", List.of("profile.NOPE"));
        tree.put("SELF", List.of("profile.SELF"));
        tree.put("PING", List.of("profile.PONG"));
        tree.put("PONG", List.of("profile.PING"));

        assertEquals(List.of("GOOD"), names(tree));
    }

    @Test
    void aDependentOfASkippedProfileIsSkippedToo() {
        Map<String, List<String>> tree = new LinkedHashMap<>();
        tree.put("GOOD", List.of("OPT_A=1"));
        tree.put("MISSING", List.of("profile.NOPE"));
        tree.put("DEPENDENT", List.of("profile.MISSING", "OPT_B=2"));
        tree.put("OK_DEPENDENT", List.of("profile.GOOD", "OPT_B=2"));

        assertEquals(List.of("GOOD", "OK_DEPENDENT"), names(tree));
    }

    @Test
    void aTreeWithoutFailuresIsUnchanged() {
        Map<String, List<String>> tree = new LinkedHashMap<>();
        tree.put("LOW", List.of("OPT_A=1"));
        tree.put("HIGH", List.of("profile.LOW", "OPT_B=2"));

        assertEquals(List.of("LOW", "HIGH"), names(tree));
    }
}
