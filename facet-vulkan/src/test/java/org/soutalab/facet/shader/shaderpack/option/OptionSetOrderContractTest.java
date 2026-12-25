package org.soutalab.facet.shader.shaderpack.option;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.shaderpack.include.AbsolutePackPath;

/**
 * OptionMenuContainer fills its unused-option pool from these maps' key sets into a
 * LinkedHashSet so a screen's "*" dump keeps insertion order, but the builder stored
 * both tables in HashMaps, so the pool - and the dump on the main screen of a pack
 * that declares no screen options - came out in hash-bucket order instead of the
 * order the pack defined its options in. The built set now answers in first-defined
 * order for both types, through merging as well as direct adds.
 */
class OptionSetOrderContractTest {

    private static final List<String> NAMES = List.of(
            "SHADOWS", "BLOOM", "WATER_REFLECTIONS", "CLOUDS", "FOG",
            "AMBIENT_OCCLUSION", "MOTION_BLUR", "DEPTH_OF_FIELD",
            "GODRAYS", "WAVING_LEAVES", "RAIN_PUDDLES", "LENS_FLARE");

    private static OptionLocation location(int line) {
        return new OptionLocation(AbsolutePackPath.fromAbsolutePath("/order-test"), line);
    }

    private static BooleanOption bool(String name) {
        return new BooleanOption(OptionType.DEFINE, name, null, true);
    }

    private static StringOption string(String name) {
        return StringOption.create(OptionType.DEFINE, name, "[LOW HIGH]", "LOW");
    }

    @Test
    void booleanAndStringOptionsKeepFirstDefinedOrder() {
        OptionSet.Builder builder = OptionSet.builder();
        for (int i = 0; i < NAMES.size(); i++) {
            builder.addBooleanOption(location(i), bool(NAMES.get(i)));
            builder.addStringOption(location(i), string("MODE_" + NAMES.get(i)));
        }

        OptionSet set = builder.build();

        assertEquals(NAMES, List.copyOf(set.getBooleanOptions().keySet()));
        assertEquals(NAMES.stream().map(name -> "MODE_" + name).toList(),
                List.copyOf(set.getStringOptions().keySet()));
        assertTrue(set.getBooleanOptions().values().stream()
                .allMatch(option -> option.getOption().getDefaultValue()));
    }

    @Test
    void mergingKeepsFirstDefinedOrderAndDuplicatePosition() {
        List<String> firstNames = NAMES.subList(0, 8);
        OptionSet.Builder first = OptionSet.builder();
        for (int i = 0; i < firstNames.size(); i++) {
            first.addBooleanOption(location(i), bool(firstNames.get(i)));
        }
        OptionSet.Builder second = OptionSet.builder();
        // BLOOM again (identical definition, merges) plus a new name after it:
        // the merge must neither move BLOOM nor let GODRAYS jump the queue.
        second.addBooleanOption(location(8), bool("BLOOM"));
        second.addBooleanOption(location(9), bool("GODRAYS"));

        OptionSet.Builder merged = OptionSet.builder();
        merged.addAll(first.build());
        merged.addAll(second.build());

        List<String> expected = new java.util.ArrayList<>(firstNames);
        expected.add("GODRAYS");
        assertEquals(expected, List.copyOf(merged.build().getBooleanOptions().keySet()));
    }

    @Test
    void droppingAnAmbiguousOptionLeavesTheRestInOrder() {
        OptionSet.Builder builder = OptionSet.builder();
        for (int i = 0; i < NAMES.size(); i++) {
            builder.addBooleanOption(location(i), bool(NAMES.get(i)));
        }
        builder.addStringOption(location(NAMES.size()), string("CLOUDS"));

        OptionSet set = builder.build();

        List<String> expected = new java.util.ArrayList<>(NAMES);
        expected.remove("CLOUDS");
        assertEquals(expected, List.copyOf(set.getBooleanOptions().keySet()));
        assertTrue(set.getStringOptions().isEmpty());
    }
}
