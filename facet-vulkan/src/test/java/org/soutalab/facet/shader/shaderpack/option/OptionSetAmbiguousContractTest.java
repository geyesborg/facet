package org.soutalab.facet.shader.shaderpack.option;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.shaderpack.include.AbsolutePackPath;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * An option whose definitions conflict on the default is ambiguous and is
 * ignored. That verdict must not depend on how many definitions follow the
 * conflict: a third definition used to find no existing entry and resurrect
 * the option with its own default.
 */
class OptionSetAmbiguousContractTest {

    private static OptionLocation location(int line) {
        return new OptionLocation(AbsolutePackPath.fromAbsolutePath("/ambiguous-option-test"), line);
    }

    private static BooleanOption bool(String name, boolean defaultValue) {
        return new BooleanOption(OptionType.DEFINE, name, null, defaultValue);
    }

    private static StringOption string(String name, String defaultValue) {
        return StringOption.create(OptionType.DEFINE, name, "[LOW HIGH]", defaultValue);
    }

    @Test
    void thirdBooleanDefinitionDoesNotResurrectAmbiguousOption() {
        OptionSet.Builder builder = OptionSet.builder();
        builder.addBooleanOption(location(0), bool("FEATURE", true));
        builder.addBooleanOption(location(1), bool("FEATURE", false));
        builder.addBooleanOption(location(2), bool("FEATURE", true));

        assertFalse(builder.build().getBooleanOptions().containsKey("FEATURE"),
                "true/false/true definitions are ambiguous regardless of the third definition");
    }

    @Test
    void booleanAmbiguityVerdictDoesNotDependOnDefinitionOrder() {
        OptionSet.Builder builder = OptionSet.builder();
        builder.addBooleanOption(location(0), bool("FEATURE", true));
        builder.addBooleanOption(location(1), bool("FEATURE", true));
        builder.addBooleanOption(location(2), bool("FEATURE", false));

        assertFalse(builder.build().getBooleanOptions().containsKey("FEATURE"));
    }

    @Test
    void thirdStringDefinitionDoesNotResurrectAmbiguousOption() {
        OptionSet.Builder builder = OptionSet.builder();
        builder.addStringOption(location(0), string("MODE", "LOW"));
        builder.addStringOption(location(1), string("MODE", "HIGH"));
        builder.addStringOption(location(2), string("MODE", "LOW"));

        assertFalse(builder.build().getStringOptions().containsKey("MODE"),
                "LOW/HIGH/LOW definitions are ambiguous regardless of the third definition");
    }

    @Test
    void consistentDefinitionsStillMerge() {
        OptionSet.Builder builder = OptionSet.builder();
        builder.addBooleanOption(location(0), bool("FEATURE", true));
        builder.addBooleanOption(location(1), bool("FEATURE", true));
        builder.addStringOption(location(2), string("MODE", "LOW"));
        builder.addStringOption(location(3), string("MODE", "LOW"));

        OptionSet set = builder.build();
        assertTrue(set.getBooleanOptions().containsKey("FEATURE"));
        assertEquals(2, set.getBooleanOptions().get("FEATURE").getLocations().size());
        assertTrue(set.getStringOptions().containsKey("MODE"));
        assertEquals(2, set.getStringOptions().get("MODE").getLocations().size());
    }

    @Test
    void ambiguityRecordedInAnotherSetRemovesTheOptionHere() {
        OptionSet.Builder ambiguous = OptionSet.builder();
        ambiguous.addBooleanOption(location(0), bool("FEATURE", true));
        ambiguous.addBooleanOption(location(1), bool("FEATURE", false));

        OptionSet.Builder builder = OptionSet.builder();
        builder.addBooleanOption(location(2), bool("FEATURE", true));
        builder.addAll(ambiguous.build());

        assertFalse(builder.build().getBooleanOptions().containsKey("FEATURE"),
                "a name that conflicted in the merged set must not survive from this builder");
    }

    private static StringOption list(String name, String defaultValue, String allowed) {
        return StringOption.create(OptionType.DEFINE, name, "[" + allowed + "]", defaultValue);
    }

    @Test
    void sameDefaultWithDifferentAllowedValuesIsAmbiguousInBothOrders() {
        OptionSet.Builder shortFirst = OptionSet.builder();
        shortFirst.addStringOption(location(0), list("QUALITY", "1", "0 1"));
        shortFirst.addStringOption(location(1), list("QUALITY", "1", "0 1 2 3"));
        assertFalse(shortFirst.build().getStringOptions().containsKey("QUALITY"),
                "the first-seen list must not silently win");

        OptionSet.Builder longFirst = OptionSet.builder();
        longFirst.addStringOption(location(0), list("QUALITY", "1", "0 1 2 3"));
        longFirst.addStringOption(location(1), list("QUALITY", "1", "0 1"));
        assertFalse(longFirst.build().getStringOptions().containsKey("QUALITY"));

        OptionSet.Builder third = OptionSet.builder();
        third.addStringOption(location(0), list("QUALITY", "1", "0 1"));
        third.addStringOption(location(1), list("QUALITY", "1", "0 1 2 3"));
        third.addStringOption(location(2), list("QUALITY", "1", "0 1"));
        assertFalse(third.build().getStringOptions().containsKey("QUALITY"),
                "a third matching definition does not resurrect it");
    }

    @Test
    void identicalAllowedValuesStillMergeWithBothLocations() {
        OptionSet.Builder builder = OptionSet.builder();
        builder.addStringOption(location(0), list("QUALITY", "1", "0 1 2 3"));
        builder.addStringOption(location(1), list("QUALITY", "1", "0 1 2 3"));

        OptionSet set = builder.build();
        assertTrue(set.getStringOptions().containsKey("QUALITY"));
        assertEquals(2, set.getStringOptions().get("QUALITY").getLocations().size());
    }

    @Test
    void sameDefaultAndListWithADifferentTypeIsAmbiguous() {
        OptionSet.Builder builder = OptionSet.builder();
        builder.addStringOption(location(0), StringOption.create(OptionType.DEFINE, "QUALITY", "[0 1]", "1"));
        builder.addStringOption(location(1), StringOption.create(OptionType.CONST, "QUALITY", "[0 1]", "1"));

        assertFalse(builder.build().getStringOptions().containsKey("QUALITY"));
    }

    @Test
    void sameDefaultWithADifferentTypeIsAmbiguousInBothOrders() {
        OptionSet.Builder defineFirst = OptionSet.builder();
        defineFirst.addBooleanOption(location(0), new BooleanOption(OptionType.DEFINE, "FEATURE", null, true));
        defineFirst.addBooleanOption(location(1), new BooleanOption(OptionType.CONST, "FEATURE", null, true));
        assertFalse(defineFirst.build().getBooleanOptions().containsKey("FEATURE"),
                "a CONST bool and a #define of the same name and default must not merge");

        OptionSet.Builder constFirst = OptionSet.builder();
        constFirst.addBooleanOption(location(0), new BooleanOption(OptionType.CONST, "FEATURE", null, true));
        constFirst.addBooleanOption(location(1), new BooleanOption(OptionType.DEFINE, "FEATURE", null, true));
        assertFalse(constFirst.build().getBooleanOptions().containsKey("FEATURE"));
    }

    @Test
    void sameTypeAndDefaultStillMergeWithBothLocations() {
        OptionSet.Builder builder = OptionSet.builder();
        builder.addBooleanOption(location(0), new BooleanOption(OptionType.CONST, "FEATURE", null, true));
        builder.addBooleanOption(location(1), new BooleanOption(OptionType.CONST, "FEATURE", null, true));

        OptionSet set = builder.build();
        assertTrue(set.getBooleanOptions().containsKey("FEATURE"));
        assertEquals(2, set.getBooleanOptions().get("FEATURE").getLocations().size());
    }
}
