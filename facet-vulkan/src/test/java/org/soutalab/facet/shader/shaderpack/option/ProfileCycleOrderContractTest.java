package org.soutalab.facet.shader.shaderpack.option;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.shaderpack.include.AbsolutePackPath;
import org.soutalab.facet.shader.shaderpack.option.values.MutableOptionValues;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Profile matching scans by precedence, but cycling must follow the order
 * the pack declared the profiles in. Next/previous used to come off the
 * precedence sort, so a pack whose constraint counts are not monotonic
 * (LOW constraining more than MEDIUM) cycled out of declaration order.
 */
class ProfileCycleOrderContractTest {

    private static OptionSet options() {
        OptionSet.Builder builder = OptionSet.builder();
        int line = 0;
        for (String name : new String[] {"OPT_A", "OPT_B", "OPT_C"}) {
            builder.addBooleanOption(
                    new OptionLocation(AbsolutePackPath.fromAbsolutePath("/profile-cycle-test"), line++),
                    new BooleanOption(OptionType.DEFINE, name, null, false));
        }
        return builder.build();
    }

    private static ProfileSet profiles(OptionSet options) {
        Map<String, List<String>> tree = new LinkedHashMap<>();
        tree.put("LOW", List.of("OPT_A=true", "OPT_B=true", "OPT_C=true"));
        tree.put("MEDIUM", List.of("OPT_A=true"));
        tree.put("HIGH", List.of("OPT_A=true", "OPT_B=true"));
        return ProfileSet.fromTree(tree, options);
    }

    @Test
    void nextAndPreviousFollowDeclarationOrder() {
        OptionSet options = options();
        ProfileSet set = profiles(options);
        // Only MEDIUM matches: LOW also needs B and C, HIGH also needs B.
        ProfileSet.ProfileResult result = set.scan(options,
                new MutableOptionValues(options, Map.of("OPT_A", "true")));

        assertTrue(result.current.isPresent());
        assertEquals("MEDIUM", result.current.get().name);
        assertEquals("HIGH", result.next.name);
        assertEquals("LOW", result.previous.name);
    }

    @Test
    void noMatchCyclesFromTheDeclaredEnds() {
        OptionSet options = options();
        ProfileSet set = profiles(options);
        ProfileSet.ProfileResult result = set.scan(options,
                new MutableOptionValues(options, Map.of()));

        assertTrue(result.current.isEmpty());
        assertEquals("LOW", result.next.name);
        assertEquals("HIGH", result.previous.name);
    }
}
