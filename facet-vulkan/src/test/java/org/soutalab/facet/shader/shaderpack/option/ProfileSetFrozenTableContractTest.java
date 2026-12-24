package org.soutalab.facet.shader.shaderpack.option;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.shaderpack.include.AbsolutePackPath;
import org.soutalab.facet.shader.shaderpack.option.values.MutableOptionValues;

/**
 * {@link ProfileSet} snapshotted its precedence-sorted profile list at
 * construction but retained the caller's declaration-order map live, so the
 * two tables could desync under a later producer mutation: a profile removed
 * from the map still matched in {@code scan()} yet had no place in the cycle
 * order next/previous are read from, a profile added to the map cycled in
 * {@code forEach()} and widened {@code constrainedOptionNames()} without ever
 * matching, and {@code size()} disagreed with both. The constructor now
 * freezes its own copy of the ordered table, so the set answers as built.
 */
class ProfileSetFrozenTableContractTest {

    private static OptionSet options() {
        OptionSet.Builder builder = OptionSet.builder();
        OptionLocation location = new OptionLocation(
                AbsolutePackPath.fromAbsolutePath("/profile-set-frozen-test"), 0);
        builder.addBooleanOption(location, new BooleanOption(OptionType.DEFINE, "BLOOM", null, false));
        builder.addStringOption(location, StringOption.create(OptionType.DEFINE, "QUALITY", "[0.5 1.0 2.0]", "1.0"));
        builder.addStringOption(location, StringOption.create(OptionType.DEFINE, "MODE", "[low high]", "low"));
        return builder.build();
    }

    private static Profile profile(String name, String... optionValues) {
        Profile.Builder builder = new Profile.Builder(name);
        for (String entry : optionValues) {
            int eq = entry.indexOf('=');
            builder.option(entry.substring(0, eq), entry.substring(eq + 1));
        }
        return builder.build();
    }

    private static LinkedHashMap<String, Profile> ordered() {
        LinkedHashMap<String, Profile> ordered = new LinkedHashMap<>();
        ordered.put("A", profile("A", "BLOOM=true", "QUALITY=2.0"));
        ordered.put("B", profile("B", "BLOOM=true"));
        return ordered;
    }

    private static List<String> names(ProfileSet set) {
        List<String> names = new ArrayList<>();
        set.forEach((name, profile) -> names.add(name));
        return names;
    }

    @Test
    void producerMutationAfterConstructionDoesNotMoveTheSet() {
        OptionSet options = options();
        LinkedHashMap<String, Profile> ordered = ordered();
        ProfileSet set = new ProfileSet(ordered);

        // Remove the matching profile, add a new one constraining another
        // option, then clear the producer's map outright.
        ordered.remove("A");
        ordered.put("C", profile("C", "MODE=high"));
        assertEquals(2, set.size());
        assertEquals(List.of("A", "B"), names(set));
        assertEquals(Set.of("BLOOM", "QUALITY"), set.constrainedOptionNames());

        ordered.clear();
        assertEquals(2, set.size());
        assertEquals(List.of("A", "B"), names(set));
        assertEquals(Set.of("BLOOM", "QUALITY"), set.constrainedOptionNames());
    }

    @Test
    void scanCycleOrderSurvivesProducerRemoval() {
        OptionSet options = options();
        LinkedHashMap<String, Profile> ordered = ordered();
        ProfileSet set = new ProfileSet(ordered);
        ordered.remove("A");
        ordered.remove("B");

        ProfileSet.ProfileResult result = set.scan(options,
                new MutableOptionValues(options, Map.of("BLOOM", "true", "QUALITY", "2.0")));

        assertTrue(result.current.isPresent());
        assertEquals("A", result.current.get().name);
        assertEquals("B", result.next.name);
        assertEquals("B", result.previous.name);
    }

    @Test
    void declarationOrderIsTheConstructionOrder() {
        LinkedHashMap<String, Profile> ordered = new LinkedHashMap<>();
        ordered.put("B", profile("B", "BLOOM=true"));
        ordered.put("A", profile("A", "BLOOM=true", "QUALITY=2.0"));
        ProfileSet set = new ProfileSet(ordered);
        ordered.clear();

        // Cycling follows declaration order (B before A), not precedence.
        assertEquals(List.of("B", "A"), names(set));
        ProfileSet.ProfileResult result = set.scan(options(),
                new MutableOptionValues(options(), Map.of("BLOOM", "true", "QUALITY", "2.0")));
        assertTrue(result.current.isPresent());
        assertEquals("A", result.current.get().name);
        assertEquals("B", result.next.name);
        assertEquals("B", result.previous.name);
    }
}
