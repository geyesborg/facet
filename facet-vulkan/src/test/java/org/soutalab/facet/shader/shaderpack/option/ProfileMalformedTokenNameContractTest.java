package org.soutalab.facet.shader.shaderpack.option;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.shaderpack.include.AbsolutePackPath;

/**
 * A dotted or slash-bearing profile token name names nothing:
 * {@code profile.foo.bar} / {@code profile.foo/bar} includes always missed
 * (profile keys refuse such names) and threw, skipping the whole profile,
 * and {@code !program.foo.bar} / {@code !program./composite} stored phantom
 * disabled programs no lookup can match. Each must warn and drop the one
 * token, like the empty-name tokens; plain, dimension-qualified and
 * any-case forms are unchanged.
 */
class ProfileMalformedTokenNameContractTest {

    private static OptionSet options() {
        OptionSet.Builder builder = OptionSet.builder();
        OptionLocation location = new OptionLocation(AbsolutePackPath.fromAbsolutePath("/profile-malformed-name-test"), 0);
        builder.addBooleanOption(location, new BooleanOption(OptionType.DEFINE, "BLOOM", null, false));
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
    void malformedIncludeDoesNotSkipTheWholeProfile() {
        for (String token : List.of("profile.foo.bar", "profile.foo/bar", "PROFILE.foo.bar")) {
            Profile profile = only(List.of(token, "BLOOM"));
            assertNotNull(profile, token);
            assertEquals("true", profile.optionValues.get("BLOOM"), token);
            assertEquals(1, profile.precedence, token);
        }
    }

    @Test
    void malformedProgramDisableStoresNothing() {
        Profile profile = only(List.of(
                "!program.foo.bar", "!program./composite", "!program.composite/",
                "!program.world0//composite", "!PROGRAM.foo.bar", "BLOOM"));
        assertNotNull(profile);
        assertEquals(List.of(), profile.disabledPrograms);
        assertEquals("true", profile.optionValues.get("BLOOM"));
    }

    @Test
    void namedAndDimensionQualifiedFormsAreUnchanged() {
        Map<String, List<String>> tree = new LinkedHashMap<>();
        tree.put("base", List.of("BLOOM"));
        tree.put("p", List.of("profile.base", "!program.composite", "!program.world0/composite"));
        ProfileSet set = ProfileSet.fromTree(tree, options());
        Profile[] profile = new Profile[1];
        set.forEach((name, p) -> {
            if (name.equals("p")) {
                profile[0] = p;
            }
        });
        assertNotNull(profile[0]);
        assertEquals("true", profile[0].optionValues.get("BLOOM"));
        assertEquals(List.of("composite", "world0/composite"), profile[0].disabledPrograms);
    }
}
