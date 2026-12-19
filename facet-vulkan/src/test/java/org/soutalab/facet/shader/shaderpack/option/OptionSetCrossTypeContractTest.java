package org.soutalab.facet.shader.shaderpack.option;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.shaderpack.include.AbsolutePackPath;

/**
 * One name defined as a boolean in one file and as a string in another survived in both option
 * maps (the per-type tombstones cannot see across types): the menu showed the boolean while the
 * string's define, macros and profile values still acted on the string. It is now ambiguous, like
 * any other conflicting option, and neither definition survives, whatever the order or merging.
 */
class OptionSetCrossTypeContractTest {

    private static OptionLocation location(int line) {
        return new OptionLocation(AbsolutePackPath.fromAbsolutePath("/cross-type-test"), line);
    }

    private static BooleanOption bool(String name) {
        return new BooleanOption(OptionType.DEFINE, name, null, true);
    }

    private static StringOption string(String name) {
        return StringOption.create(OptionType.DEFINE, name, "[LOW HIGH]", "LOW");
    }

    private static void assertGone(OptionSet set, String name) {
        assertFalse(set.getBooleanOptions().containsKey(name), "boolean " + name);
        assertFalse(set.getStringOptions().containsKey(name), "string " + name);
    }

    @Test
    void aBooleanAndAStringWithTheSameNameAreBothDropped() {
        OptionSet.Builder builder = OptionSet.builder();
        builder.addBooleanOption(location(0), bool("FEATURE"));
        builder.addStringOption(location(1), string("FEATURE"));
        builder.addBooleanOption(location(2), bool("OTHER"));

        OptionSet set = builder.build();

        assertGone(set, "FEATURE");
        assertTrue(set.getBooleanOptions().containsKey("OTHER"), "unrelated options are untouched");
    }

    @Test
    void theOrderDoesNotMatter() {
        OptionSet.Builder builder = OptionSet.builder();
        builder.addStringOption(location(0), string("FEATURE"));
        builder.addBooleanOption(location(1), bool("FEATURE"));

        assertGone(builder.build(), "FEATURE");
    }

    @Test
    void theVerdictSurvivesMergingAndLaterDefinitions() {
        OptionSet.Builder first = OptionSet.builder();
        first.addBooleanOption(location(0), bool("FEATURE"));
        OptionSet booleans = first.build();
        OptionSet.Builder second = OptionSet.builder();
        second.addStringOption(location(1), string("FEATURE"));
        OptionSet strings = second.build();

        OptionSet.Builder merged = OptionSet.builder();
        merged.addAll(booleans);
        merged.addAll(strings);
        OptionSet mergedSet = merged.build();
        assertGone(mergedSet, "FEATURE");

        // a third definition of either type, merged afterwards, must not resurrect it
        OptionSet.Builder again = OptionSet.builder();
        again.addAll(mergedSet);
        again.addBooleanOption(location(2), bool("FEATURE"));
        again.addStringOption(location(3), string("FEATURE"));
        assertGone(again.build(), "FEATURE");
    }

    @Test
    void sameTypeDefinitionsOfDifferentNamesAreUnaffected() {
        OptionSet.Builder builder = OptionSet.builder();
        builder.addBooleanOption(location(0), bool("A"));
        builder.addStringOption(location(1), string("B"));

        OptionSet set = builder.build();

        assertTrue(set.getBooleanOptions().containsKey("A"));
        assertTrue(set.getStringOptions().containsKey("B"));
    }
}
