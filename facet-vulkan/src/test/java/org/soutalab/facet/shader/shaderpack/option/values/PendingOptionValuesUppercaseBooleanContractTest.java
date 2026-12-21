package org.soutalab.facet.shader.shaderpack.option.values;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.shaderpack.OptionalBoolean;
import org.soutalab.facet.shader.shaderpack.include.AbsolutePackPath;
import org.soutalab.facet.shader.shaderpack.option.BooleanOption;
import org.soutalab.facet.shader.shaderpack.option.OptionLocation;
import org.soutalab.facet.shader.shaderpack.option.OptionSet;
import org.soutalab.facet.shader.shaderpack.option.OptionType;

/**
 * The pending view answers exactly as {@code MutableOptionValues.addAll}
 * merges it, so a pending boolean spelled in any case ({@code TRUE}) reads
 * as that boolean in the menu view, not as the default it would apply as.
 */
class PendingOptionValuesUppercaseBooleanContractTest {

    private static OptionSet options() {
        OptionSet.Builder builder = OptionSet.builder();
        OptionLocation location =
                new OptionLocation(AbsolutePackPath.fromAbsolutePath("/pending-values-test"), 0);
        // SHADOWS defaults on, BLOOM defaults off, so each spelling moves one of them.
        builder.addBooleanOption(location, new BooleanOption(OptionType.DEFINE, "SHADOWS", null, true));
        builder.addBooleanOption(location, new BooleanOption(OptionType.DEFINE, "BLOOM", null, false));
        return builder.build();
    }

    private static PendingOptionValues pending(Map<String, String> edits) {
        OptionSet options = options();
        return new PendingOptionValues(new MutableOptionValues(options, Map.of()).toImmutable(), edits);
    }

    @Test
    void uppercaseSpellingsApply() {
        PendingOptionValues values = pending(Map.of("BLOOM", "TRUE", "SHADOWS", "FALSE"));
        assertTrue(values.getBooleanValueOrDefault("BLOOM"));
        assertFalse(values.getBooleanValueOrDefault("SHADOWS"));
        assertEquals(OptionalBoolean.TRUE, values.getBooleanValue("BLOOM"));
        assertEquals(OptionalBoolean.FALSE, values.getBooleanValue("SHADOWS"));
    }

    @Test
    void mixedCaseAndPaddedSpellingsApply() {
        PendingOptionValues values = pending(Map.of("BLOOM", " True ", "SHADOWS", "False"));
        assertTrue(values.getBooleanValueOrDefault("BLOOM"));
        assertFalse(values.getBooleanValueOrDefault("SHADOWS"));
    }

    @Test
    void lowercaseAndGarbageAreUnchanged() {
        PendingOptionValues values = pending(Map.of("BLOOM", "true", "SHADOWS", "false"));
        assertTrue(values.getBooleanValueOrDefault("BLOOM"));
        assertFalse(values.getBooleanValueOrDefault("SHADOWS"));

        PendingOptionValues garbage = pending(Map.of("BLOOM", "maybe", "SHADOWS", ""));
        assertFalse(garbage.getBooleanValueOrDefault("BLOOM"), "garbage resets to the default");
        assertTrue(garbage.getBooleanValueOrDefault("SHADOWS"), "garbage resets to the default");
        assertEquals(OptionalBoolean.DEFAULT, garbage.getBooleanValue("BLOOM"));
    }
}
