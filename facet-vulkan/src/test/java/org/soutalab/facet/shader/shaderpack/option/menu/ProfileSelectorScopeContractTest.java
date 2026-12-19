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

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Two profile selectors (<profile> and <profile2>) are independent:
 * applying a profile from one must not wipe the other selector's values
 * or manual edits to options its own set does not constrain, while
 * switching profiles within one selector still clears the previous
 * profile's values (BH8-3). The second selector is also identifiable
 * for labelling via {@link ProfileElementTracker}.
 */
class ProfileSelectorScopeContractTest {

    private static OptionSet optionSet() {
        OptionLocation location =
                new OptionLocation(AbsolutePackPath.fromAbsolutePath("/profile2-test"), 0);
        OptionSet.Builder builder = OptionSet.builder();
        builder.addBooleanOption(location,
                new BooleanOption(OptionType.DEFINE, "SHADOWS", null, true));
        builder.addBooleanOption(location,
                new BooleanOption(OptionType.DEFINE, "BLOOM", null, false));
        builder.addStringOption(location,
                StringOption.create(OptionType.DEFINE, "QUALITY", "[LOW HIGH]", "LOW"));
        return builder.build();
    }

    private static OptionMenuProfileElement element(OptionSet options, Profile... profiles) {
        LinkedHashMap<String, Profile> byName = new LinkedHashMap<>();
        for (Profile profile : profiles) {
            byName.put(profile.name, profile);
        }
        return new OptionMenuProfileElement(new ProfileSet(byName), options,
                new MutableOptionValues(options, Map.of()));
    }

    @Test
    void secondSelectorKeepsFirstSelectorValuesAndManualEdits() {
        OptionSet options = optionSet();
        Profile qualityHigh = new Profile.Builder("High").option("QUALITY", "HIGH").build();
        Profile bloomOn = new Profile.Builder("BloomOn").option("BLOOM", "true").build();
        Profile bloomOff = new Profile.Builder("BloomOff").option("BLOOM", "false").build();
        OptionMenuProfileElement first = element(options, qualityHigh);
        OptionMenuProfileElement second = element(options, bloomOn, bloomOff);

        Map<String, String> pending = new HashMap<>();
        first.applyProfile(qualityHigh, pending);
        pending.put("SHADOWS", "false"); // manual edit, constrained by neither set
        second.applyProfile(bloomOn, pending);

        assertEquals(Map.of("QUALITY", "HIGH", "SHADOWS", "false", "BLOOM", "true"), pending,
                "cycling <profile2> must keep <profile>'s value and the manual edit");

        // Switching within the second selector still replaces its own values.
        second.applyProfile(bloomOff, pending);
        assertEquals(Map.of("QUALITY", "HIGH", "SHADOWS", "false", "BLOOM", "false"), pending);
    }

    @Test
    void switchingWithinOneSelectorClearsPreviousProfileValues() {
        OptionSet options = optionSet();
        Profile full = new Profile.Builder("Full")
                .option("QUALITY", "HIGH").option("BLOOM", "true").build();
        Profile plain = new Profile.Builder("Plain").option("QUALITY", "LOW").build();
        OptionMenuProfileElement selector = element(options, full, plain);

        Map<String, String> pending = new HashMap<>();
        selector.applyProfile(full, pending);
        selector.applyProfile(plain, pending);

        assertEquals(Map.of("QUALITY", "LOW"), pending,
                "BLOOM was constrained by the previous profile in this set, so it resets");
    }

    @Test
    void secondSelectorElementIsIdentifiableForLabelling() {
        OptionSet options = optionSet();
        OptionMenuProfileElement first = element(options,
                new Profile.Builder("A").option("QUALITY", "HIGH").build());
        OptionMenuProfileElement second = ProfileElementTracker.markSecondProfileSet(element(options,
                new Profile.Builder("B").option("BLOOM", "true").build()));

        assertFalse(ProfileElementTracker.isSecondProfileSet(first));
        assertTrue(ProfileElementTracker.isSecondProfileSet(second));
    }
}
