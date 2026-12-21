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
 * A boolean option value typed manually into the config .txt in any case
 * ({@code BLOOM=TRUE}) is that boolean, not an invalid value that keeps
 * the default; profile booleans already canonicalise any case.
 */
class MutableOptionValuesUppercaseBooleanContractTest {

    private static OptionSet options() {
        OptionSet.Builder builder = OptionSet.builder();
        OptionLocation location =
                new OptionLocation(AbsolutePackPath.fromAbsolutePath("/option-values-test"), 0);
        // SHADOWS defaults on, BLOOM defaults off, so each spelling moves one of them.
        builder.addBooleanOption(location, new BooleanOption(OptionType.DEFINE, "SHADOWS", null, true));
        builder.addBooleanOption(location, new BooleanOption(OptionType.DEFINE, "BLOOM", null, false));
        return builder.build();
    }

    @Test
    void uppercaseSpellingsApply() {
        MutableOptionValues values = new MutableOptionValues(options(),
                Map.of("BLOOM", "TRUE", "SHADOWS", "FALSE"));
        assertTrue(values.getBooleanValueOrDefault("BLOOM"));
        assertFalse(values.getBooleanValueOrDefault("SHADOWS"));
        assertEquals(OptionalBoolean.TRUE, values.getBooleanValue("BLOOM"));
        assertEquals(OptionalBoolean.FALSE, values.getBooleanValue("SHADOWS"));
    }

    @Test
    void mixedCaseAndPaddedSpellingsApply() {
        MutableOptionValues values = new MutableOptionValues(options(),
                Map.of("BLOOM", " True ", "SHADOWS", "False"));
        assertTrue(values.getBooleanValueOrDefault("BLOOM"));
        assertFalse(values.getBooleanValueOrDefault("SHADOWS"));
    }

    @Test
    void lowercaseAndGarbageAreUnchanged() {
        MutableOptionValues values = new MutableOptionValues(options(),
                Map.of("BLOOM", "true", "SHADOWS", "false"));
        assertTrue(values.getBooleanValueOrDefault("BLOOM"));
        assertFalse(values.getBooleanValueOrDefault("SHADOWS"));

        MutableOptionValues garbage = new MutableOptionValues(options(),
                Map.of("BLOOM", "maybe", "SHADOWS", ""));
        assertFalse(garbage.getBooleanValueOrDefault("BLOOM"), "garbage keeps the default");
        assertTrue(garbage.getBooleanValueOrDefault("SHADOWS"), "garbage keeps the default");
        assertEquals(OptionalBoolean.DEFAULT, garbage.getBooleanValue("BLOOM"));
    }
}
