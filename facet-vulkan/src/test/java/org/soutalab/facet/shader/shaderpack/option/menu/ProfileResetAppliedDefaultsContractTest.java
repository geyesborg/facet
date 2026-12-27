package org.soutalab.facet.shader.shaderpack.option.menu;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.shaderpack.include.AbsolutePackPath;
import org.soutalab.facet.shader.shaderpack.option.BooleanOption;
import org.soutalab.facet.shader.shaderpack.option.OptionLocation;
import org.soutalab.facet.shader.shaderpack.option.OptionSet;
import org.soutalab.facet.shader.shaderpack.option.OptionType;
import org.soutalab.facet.shader.shaderpack.option.Profile;
import org.soutalab.facet.shader.shaderpack.option.ProfileSet;
import org.soutalab.facet.shader.shaderpack.option.StringOption;
import org.soutalab.facet.shader.shaderpack.option.values.MutableOptionValues;
import org.soutalab.facet.shader.shaderpack.option.values.OptionValues;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Applying a profile must reset options constrained by another profile in
 * the same set to their pack defaults even when the pack currently applies a
 * non-default value: dropping the pending entry would let the pending view
 * fall back to the applied value and keep the previous profile's option.
 * Unconstrained manual edits survive the switch.
 */
class ProfileResetAppliedDefaultsContractTest {

    private static OptionSet optionSet() {
        OptionLocation location =
                new OptionLocation(AbsolutePackPath.fromAbsolutePath("/profile-reset-test"), 0);
        OptionSet.Builder builder = OptionSet.builder();
        builder.addBooleanOption(location,
                new BooleanOption(OptionType.DEFINE, "SHADOWS", null, true));
        builder.addBooleanOption(location,
                new BooleanOption(OptionType.DEFINE, "BLOOM", null, false));
        builder.addStringOption(location,
                StringOption.create(OptionType.DEFINE, "QUALITY", "[LOW HIGH]", "LOW"));
        return builder.build();
    }

    private static OptionMenuProfileElement element(OptionSet options,
            Map<String, String> appliedValues, Profile... profiles) {
        LinkedHashMap<String, Profile> byName = new LinkedHashMap<>();
        for (Profile profile : profiles) {
            byName.put(profile.name, profile);
        }
        return new OptionMenuProfileElement(new ProfileSet(byName), options,
                new MutableOptionValues(options, appliedValues));
    }

    @Test
    void applyingProfileRestoresDefaultsConstrainedByAnotherProfileInTheSet() {
        OptionSet options = optionSet();
        Profile noShadows = new Profile.Builder("NoShadows").option("SHADOWS", "false").build();
        Profile quality = new Profile.Builder("Quality").option("QUALITY", "HIGH").build();
        OptionMenuProfileElement element = element(options, Map.of("SHADOWS", "false"),
                noShadows, quality);

        Map<String, String> pending = new HashMap<>();
        pending.put("SHADOWS", "false");
        pending.put("BLOOM", "true"); // manual edit outside the constrained set

        element.applyProfile(quality, pending);

        assertEquals(Map.of("SHADOWS", "true", "QUALITY", "HIGH", "BLOOM", "true"), pending,
                "SHADOWS was applied false, so switching to Quality writes its pack default true");
        OptionValues view = element.getPendingOptionValues(pending);
        assertTrue(view.getBooleanValueOrDefault("SHADOWS"),
                "the pending view resolves SHADOWS to the pack default, not the applied false");
        assertEquals("HIGH", view.getStringValueOrDefault("QUALITY"));
        assertTrue(view.getBooleanValueOrDefault("BLOOM"),
                "a manual edit outside the constrained set survives");
    }

    @Test
    void switchingBackClearsTheOtherProfilesAppliedOptionAndKeepsManualEdits() {
        OptionSet options = optionSet();
        Profile noShadows = new Profile.Builder("NoShadows").option("SHADOWS", "false").build();
        Profile quality = new Profile.Builder("Quality").option("QUALITY", "HIGH").build();
        OptionMenuProfileElement element = element(options,
                Map.of("SHADOWS", "false", "QUALITY", "HIGH"), noShadows, quality);

        Map<String, String> pending = new HashMap<>();
        pending.put("SHADOWS", "false");
        pending.put("BLOOM", "true"); // manual edit outside the constrained set

        element.applyProfile(quality, pending);
        element.applyProfile(noShadows, pending);

        assertEquals(Map.of("SHADOWS", "false", "QUALITY", "LOW", "BLOOM", "true"), pending,
                "applied QUALITY=HIGH resets to the pack default LOW, and the manual BLOOM edit survives");
        OptionValues view = element.getPendingOptionValues(pending);
        assertFalse(view.getBooleanValueOrDefault("SHADOWS"));
        assertEquals("LOW", view.getStringValueOrDefault("QUALITY"),
                "the pending view resolves QUALITY to the pack default, not the applied HIGH");
        assertTrue(view.getBooleanValueOrDefault("BLOOM"));
    }
}
