package org.soutalab.facet.shader.shaderpack.option;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.shaderpack.include.AbsolutePackPath;

/**
 * isBooleanOption is the frozen boolean table's lookup, but a null name fell
 * straight into ImmutableMap.containsKey and died with an unnamed NPE inside
 * Guava, naming neither the table nor the argument. The lookup now refuses a
 * null name by name; known, unknown, and string-only names answer as before.
 */
class OptionSetBooleanLookupContractTest {

    private static OptionLocation location(int line) {
        return new OptionLocation(AbsolutePackPath.fromAbsolutePath("/lookup-test"), line);
    }

    private static OptionSet set() {
        OptionSet.Builder builder = OptionSet.builder();
        builder.addBooleanOption(location(1),
                new BooleanOption(OptionType.DEFINE, "SHADOWS", null, true));
        builder.addStringOption(location(2),
                StringOption.create(OptionType.DEFINE, "MODE", "[LOW HIGH]", "LOW"));
        return builder.build();
    }

    @Test
    void nullNameIsRefusedByName() {
        NullPointerException e = assertThrows(NullPointerException.class,
                () -> set().isBooleanOption(null));
        assertEquals("name", e.getMessage());
    }

    @Test
    void knownBooleanNameAnswersTrue() {
        assertTrue(set().isBooleanOption("SHADOWS"));
    }

    @Test
    void unknownNameAnswersFalse() {
        assertFalse(set().isBooleanOption("NO_SUCH_OPTION"));
    }

    @Test
    void stringOnlyNameAnswersFalse() {
        assertFalse(set().isBooleanOption("MODE"));
    }
}
