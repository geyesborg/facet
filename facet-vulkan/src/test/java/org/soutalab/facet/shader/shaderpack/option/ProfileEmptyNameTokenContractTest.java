package org.soutalab.facet.shader.shaderpack.option;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.shaderpack.include.AbsolutePackPath;

/**
 * An empty-name profile token names nothing: {@code !}, {@code =high} and
 * {@code :high} stored a phantom {@code ""} entry that {@code matches()}
 * ignores but that inflates the profile's precedence
 * ({@code optionValues.size()}), {@code !program.} disabled a phantom
 * {@code ""} program, and {@code profile.} threw and skipped the whole
 * profile. Each must warn and drop the one token, like an unknown bare
 * option; named entries, including undeclared {@code name=value} options,
 * are stored as written (an undeclared name no longer counts toward
 * precedence; see ProfileMatchingContractTest).
 */
class ProfileEmptyNameTokenContractTest {

    private static OptionSet options() {
        OptionSet.Builder builder = OptionSet.builder();
        OptionLocation location = new OptionLocation(AbsolutePackPath.fromAbsolutePath("/profile-empty-name-test"), 0);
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
    void emptyNameTokensStoreNothing() {
        for (String token : List.of("!", "=high", ":high")) {
            Profile profile = only(List.of(token));
            assertNotNull(profile, token);
            assertTrue(profile.optionValues.isEmpty(), token);
            assertEquals(0, profile.precedence, token);
        }
    }

    @Test
    void emptyProgramDisableStoresNothing() {
        Profile profile = only(List.of("!program."));
        assertNotNull(profile);
        assertTrue(profile.disabledPrograms.isEmpty());
    }

    @Test
    void emptyProfileIncludeDoesNotSkipTheWholeProfile() {
        Profile profile = only(List.of("profile.", "BLOOM"));
        assertNotNull(profile);
        assertEquals("true", profile.optionValues.get("BLOOM"));
        assertEquals(1, profile.precedence);
    }

    @Test
    void namedEntriesAreUnchanged() {
        Profile profile = only(List.of("BLOOM", "!program.composite", "QUALITY=high", "=high"));
        assertEquals("true", profile.optionValues.get("BLOOM"));
        // An option the pack does not declare keeps its raw value, as before,
        // but does not count toward precedence.
        assertEquals("high", profile.optionValues.get("QUALITY"));
        assertFalse(profile.optionValues.containsKey(""));
        assertEquals(1, profile.precedence);
        assertEquals(List.of("composite"), profile.disabledPrograms);
    }
}
