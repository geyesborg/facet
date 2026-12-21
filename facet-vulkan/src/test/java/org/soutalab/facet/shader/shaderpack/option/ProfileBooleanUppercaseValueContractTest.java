package org.soutalab.facet.shader.shaderpack.option;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.shaderpack.include.AbsolutePackPath;
import org.soutalab.facet.shader.shaderpack.option.values.MutableOptionValues;

/**
 * A boolean option written in a profile as {@code BLOOM=TRUE} or {@code SHADOWS=FALSE} matched
 * neither exact-lowercase token, so it warned as invalid and dropped, keeping the default, while
 * the shaders.properties boolean grammar strip+case-folds and the bare/{@code !} profile forms
 * already store the canonical spelling. Any-case true/false now normalises to the same.
 */
class ProfileBooleanUppercaseValueContractTest {

    private static OptionSet options() {
        OptionSet.Builder builder = OptionSet.builder();
        OptionLocation location = new OptionLocation(
                AbsolutePackPath.fromAbsolutePath("/profile-boolean-uppercase-test"), 0);
        // SHADOWS defaults on, BLOOM defaults off, so each spelling moves one of them.
        builder.addBooleanOption(location, new BooleanOption(OptionType.DEFINE, "SHADOWS", null, true));
        builder.addBooleanOption(location, new BooleanOption(OptionType.DEFINE, "BLOOM", null, false));
        return builder.build();
    }

    private static Profile only(String entry) {
        Map<String, List<String>> tree = new LinkedHashMap<>();
        tree.put("p", List.of(entry));
        ProfileSet[] holder = new ProfileSet[1];
        holder[0] = ProfileSet.fromTree(tree, options());
        Profile[] profile = new Profile[1];
        holder[0].forEach((name, p) -> profile[0] = p);
        return profile[0];
    }

    @Test
    void uppercaseSpellingsNormaliseToTheCanonicalBooleanTokens() {
        for (String separator : List.of("=", ":")) {
            assertEquals("true", only("BLOOM" + separator + "TRUE").optionValues.get("BLOOM"), separator);
            assertEquals("true", only("BLOOM" + separator + "True").optionValues.get("BLOOM"), separator);
            assertEquals("false", only("SHADOWS" + separator + "FALSE").optionValues.get("SHADOWS"), separator);
            assertEquals("false", only("SHADOWS" + separator + "False").optionValues.get("SHADOWS"), separator);
        }
    }

    @Test
    void anUppercaseValueMatchesAndApplies() {
        OptionSet options = options();
        Profile bloomOn = only("BLOOM=TRUE");
        MutableOptionValues values = new MutableOptionValues(options, Map.of());
        assertFalse(bloomOn.matches(options, values), "BLOOM is off by default");

        values.addAll(bloomOn.optionValues);
        assertTrue(values.getBooleanValueOrDefault("BLOOM"), "applying BLOOM=TRUE turns it on");
        assertTrue(bloomOn.matches(options, values), "and the profile then matches");

        Profile shadowsOff = only("SHADOWS=FALSE");
        MutableOptionValues other = new MutableOptionValues(options, Map.of());
        other.addAll(shadowsOff.optionValues);
        assertFalse(other.getBooleanValueOrDefault("SHADOWS"));
        assertTrue(shadowsOff.matches(options, other));
    }

    @Test
    void garbageAndNonBooleanEntriesAreUnchanged() {
        assertFalse(only("BLOOM=MAYBE").optionValues.containsKey("BLOOM"));
        assertFalse(only("SHADOWS:2").optionValues.containsKey("SHADOWS"));
        // An option the pack does not declare as boolean keeps its raw value, as before.
        assertEquals("HIGH", only("QUALITY=HIGH").optionValues.get("QUALITY"));
    }
}
