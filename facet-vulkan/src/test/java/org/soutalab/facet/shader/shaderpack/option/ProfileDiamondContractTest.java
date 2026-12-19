package org.soutalab.facet.shader.shaderpack.option;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * A profile that two of its dependencies both include (a diamond) is not a
 * cycle. It used to be reported as "recursively included", because a
 * dependency stayed on the ancestor list after its branch finished, so the
 * pack failed to load. A real cycle must still be refused.
 */
class ProfileDiamondContractTest {

    private static ProfileSet build(Map<String, List<String>> tree) {
        return ProfileSet.fromTree(tree, OptionSet.builder().build());
    }

    @Test
    void sharedDependencyOfTwoBranchesIsNotRecursion() {
        Map<String, List<String>> tree = new LinkedHashMap<>();
        tree.put("base", List.of("OPT_A=1"));
        tree.put("left", List.of("profile.base", "OPT_B=2"));
        tree.put("right", List.of("profile.base", "OPT_C=3"));
        tree.put("top", List.of("profile.left", "profile.right"));

        ProfileSet set = build(tree);

        assertEquals(4, set.size());
    }

    @Test
    void sameDependencyListedTwiceInOneProfileIsNotRecursion() {
        Map<String, List<String>> tree = new LinkedHashMap<>();
        tree.put("base", List.of("OPT_A=1"));
        tree.put("top", List.of("profile.base", "profile.base"));

        assertEquals(2, build(tree).size());
    }

    @Test
    void realCyclesAreStillRefused() {
        Map<String, List<String>> twoStep = new LinkedHashMap<>();
        twoStep.put("a", List.of("profile.b"));
        twoStep.put("b", List.of("profile.a"));
        assertThrows(IllegalArgumentException.class, () -> build(twoStep));

        Map<String, List<String>> self = new LinkedHashMap<>();
        self.put("a", List.of("profile.a"));
        assertThrows(IllegalArgumentException.class, () -> build(self));

        Map<String, List<String>> viaDiamond = new LinkedHashMap<>();
        viaDiamond.put("base", List.of("profile.top"));
        viaDiamond.put("left", List.of("profile.base"));
        viaDiamond.put("right", List.of("profile.base"));
        viaDiamond.put("top", List.of("profile.left", "profile.right"));
        assertThrows(IllegalArgumentException.class, () -> build(viaDiamond));
    }
}
