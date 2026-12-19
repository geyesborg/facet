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
 * A boolean option written in a profile with an explicit {@code =1} / {@code =0} value kept its
 * raw token, so the profile never matched (the matcher compares "true"/"false") and never applied
 * (the value read as invalid, so the default). The bare and {@code !} forms already stored the
 * canonical spelling; the explicit forms now normalise to the same.
 */
class ProfileBooleanValueContractTest {

    private static OptionSet options() {
        OptionSet.Builder builder = OptionSet.builder();
        OptionLocation location = new OptionLocation(AbsolutePackPath.fromAbsolutePath("/profile-boolean-test"), 0);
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
    void numericSpellingsNormaliseToTheCanonicalBooleanTokens() {
        for (String separator : List.of("=", ":")) {
            assertEquals("true", only("BLOOM" + separator + "1").optionValues.get("BLOOM"), separator);
            assertEquals("true", only("BLOOM" + separator + "true").optionValues.get("BLOOM"), separator);
            assertEquals("false", only("SHADOWS" + separator + "0").optionValues.get("SHADOWS"), separator);
            assertEquals("false", only("SHADOWS" + separator + "false").optionValues.get("SHADOWS"), separator);
        }
    }

    @Test
    void anExplicitNumericValueMatchesAndApplies() {
        OptionSet options = options();
        Profile bloomOn = only("BLOOM=1");
        MutableOptionValues values = new MutableOptionValues(options, Map.of());
        assertFalse(bloomOn.matches(options, values), "BLOOM is off by default");

        values.addAll(bloomOn.optionValues);
        assertTrue(values.getBooleanValueOrDefault("BLOOM"), "applying BLOOM=1 turns it on");
        assertTrue(bloomOn.matches(options, values), "and the profile then matches");

        Profile shadowsOff = only("SHADOWS=0");
        MutableOptionValues other = new MutableOptionValues(options, Map.of());
        assertFalse(shadowsOff.matches(options, other), "SHADOWS is on by default");
        other.addAll(shadowsOff.optionValues);
        assertFalse(other.getBooleanValueOrDefault("SHADOWS"));
        assertTrue(shadowsOff.matches(options, other));
    }

    @Test
    void anUnreadableBooleanValueIsDroppedNotStored() {
        assertFalse(only("BLOOM=maybe").optionValues.containsKey("BLOOM"));
        assertFalse(only("BLOOM=").optionValues.containsKey("BLOOM"));
        assertFalse(only("SHADOWS:2").optionValues.containsKey("SHADOWS"));
    }

    @Test
    void bareNegatedAndNonBooleanEntriesAreUnchanged() {
        assertEquals("true", only("BLOOM").optionValues.get("BLOOM"));
        assertEquals("false", only("!SHADOWS").optionValues.get("SHADOWS"));
        // An option the pack does not declare as boolean keeps its raw value, as before.
        assertEquals("high", only("QUALITY=high").optionValues.get("QUALITY"));
        assertEquals("2", only("QUALITY:2").optionValues.get("QUALITY"));
    }
}
