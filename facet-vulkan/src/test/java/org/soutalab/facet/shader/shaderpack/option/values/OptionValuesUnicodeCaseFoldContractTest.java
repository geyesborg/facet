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
 * The boolean spellings are fixed ASCII words recognised in any ASCII case,
 * but {@code equalsIgnoreCase} also folds Unicode case, so a long-s
 * {@code fal\u017fe} landed as {@code false} instead of reading as an
 * invalid value that keeps (materialised) or resets to (pending) the
 * default. Both readers match ASCII-only so they stay in parity.
 */
class OptionValuesUnicodeCaseFoldContractTest {

    private static OptionSet options() {
        OptionSet.Builder builder = OptionSet.builder();
        OptionLocation location =
                new OptionLocation(AbsolutePackPath.fromAbsolutePath("/option-values-fold-test"), 0);
        // SHADOWS defaults on, BLOOM defaults off, so each spelling moves one of them.
        builder.addBooleanOption(location, new BooleanOption(OptionType.DEFINE, "SHADOWS", null, true));
        builder.addBooleanOption(location, new BooleanOption(OptionType.DEFINE, "BLOOM", null, false));
        return builder.build();
    }

    @Test
    void longSFalseIsInvalidInMaterialisedValues() {
        MutableOptionValues values = new MutableOptionValues(options(),
                Map.of("SHADOWS", "fal\u017fe", "BLOOM", "TRUE"));
        assertTrue(values.getBooleanValueOrDefault("SHADOWS"), "long-s spelling keeps the default");
        assertEquals(OptionalBoolean.DEFAULT, values.getBooleanValue("SHADOWS"));
        assertTrue(values.getBooleanValueOrDefault("BLOOM"), "ASCII any-case still applies");
    }

    @Test
    void longSFalseIsInvalidInPendingView() {
        OptionSet options = options();
        PendingOptionValues values = new PendingOptionValues(
                new MutableOptionValues(options, Map.of()).toImmutable(),
                Map.of("SHADOWS", "fal\u017fe", "BLOOM", "True"));
        assertTrue(values.getBooleanValueOrDefault("SHADOWS"), "long-s spelling resets to the default");
        assertEquals(OptionalBoolean.DEFAULT, values.getBooleanValue("SHADOWS"));
        assertTrue(values.getBooleanValueOrDefault("BLOOM"), "ASCII any-case still applies");
    }

    @Test
    void asciiSpellingsAreUnchanged() {
        MutableOptionValues values = new MutableOptionValues(options(),
                Map.of("BLOOM", " true ", "SHADOWS", "FALSE"));
        assertTrue(values.getBooleanValueOrDefault("BLOOM"));
        assertFalse(values.getBooleanValueOrDefault("SHADOWS"));
        assertEquals(OptionalBoolean.FALSE, values.getBooleanValue("SHADOWS"));
    }
}
