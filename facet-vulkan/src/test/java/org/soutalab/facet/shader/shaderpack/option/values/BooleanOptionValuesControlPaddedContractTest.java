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
 * A control-padded boolean option value ({@code \u001ctrue}) is not the
 * canonical spelling: token whitespace is ASCII, so it resets to the
 * default like an em-space pad, in both the applied values and the
 * pending view.
 */
class BooleanOptionValuesControlPaddedContractTest {

    private static OptionSet options() {
        OptionSet.Builder builder = OptionSet.builder();
        OptionLocation location =
                new OptionLocation(AbsolutePackPath.fromAbsolutePath("/option-values-test"), 0);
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
    void controlPaddedSpellingsResetToDefault() {
        Map<String, String> edits = Map.of("BLOOM", "\u001ctrue", "SHADOWS", "\u0001false");
        MutableOptionValues values = new MutableOptionValues(options(), edits);
        assertFalse(values.getBooleanValueOrDefault("BLOOM"), "control pad keeps the default");
        assertTrue(values.getBooleanValueOrDefault("SHADOWS"), "control pad keeps the default");
        assertEquals(OptionalBoolean.DEFAULT, values.getBooleanValue("BLOOM"));
        assertEquals(OptionalBoolean.DEFAULT, values.getBooleanValue("SHADOWS"));

        PendingOptionValues view = pending(edits);
        assertFalse(view.getBooleanValueOrDefault("BLOOM"), "pending view matches addAll");
        assertTrue(view.getBooleanValueOrDefault("SHADOWS"), "pending view matches addAll");
        assertEquals(OptionalBoolean.DEFAULT, view.getBooleanValue("BLOOM"));
    }

    @Test
    void controlPaddedDigitsResetToDefault() {
        Map<String, String> edits = Map.of("BLOOM", "1\u001f", "SHADOWS", "\u00000");
        MutableOptionValues values = new MutableOptionValues(options(), edits);
        assertFalse(values.getBooleanValueOrDefault("BLOOM"));
        assertTrue(values.getBooleanValueOrDefault("SHADOWS"));

        PendingOptionValues view = pending(edits);
        assertFalse(view.getBooleanValueOrDefault("BLOOM"));
        assertTrue(view.getBooleanValueOrDefault("SHADOWS"));
    }

    @Test
    void canonicalAnyCaseAndAsciiPaddedStillApply() {
        Map<String, String> edits = Map.of("BLOOM", " \tTRUE\r\n", "SHADOWS", "\u000bFalse\f");
        MutableOptionValues values = new MutableOptionValues(options(), edits);
        assertTrue(values.getBooleanValueOrDefault("BLOOM"));
        assertFalse(values.getBooleanValueOrDefault("SHADOWS"));

        PendingOptionValues view = pending(edits);
        assertTrue(view.getBooleanValueOrDefault("BLOOM"));
        assertFalse(view.getBooleanValueOrDefault("SHADOWS"));

        MutableOptionValues digits = new MutableOptionValues(options(),
                Map.of("BLOOM", "1", "SHADOWS", "0"));
        assertTrue(digits.getBooleanValueOrDefault("BLOOM"));
        assertFalse(digits.getBooleanValueOrDefault("SHADOWS"));
    }
}
