package org.soutalab.facet.shader.shaderpack.option;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.shaderpack.OptionalBoolean;
import org.soutalab.facet.shader.shaderpack.include.AbsolutePackPath;
import org.soutalab.facet.shader.shaderpack.option.values.MutableOptionValues;
import org.soutalab.facet.shader.shaderpack.option.values.PendingOptionValues;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Boolean option values accept the 1/0 spellings every neighbouring boolean
 * grammar accepts (shaders.properties directives, profile entries): a saved
 * or hand-edited {@code BLOOM=1} used to read as invalid and keep the
 * default, in both the materialized values and the pending menu view.
 */
class BooleanNumericValueContractTest {

    private static OptionSet options() {
        OptionSet.Builder builder = OptionSet.builder();
        builder.addBooleanOption(
                new OptionLocation(AbsolutePackPath.fromAbsolutePath("/boolean-numeric-test"), 0),
                new BooleanOption(OptionType.DEFINE, "BLOOM", null, false));
        builder.addBooleanOption(
                new OptionLocation(AbsolutePackPath.fromAbsolutePath("/boolean-numeric-test"), 1),
                new BooleanOption(OptionType.DEFINE, "SHADOWS", null, true));
        return builder.build();
    }

    @Test
    void numericSpellingsLandInMaterializedValues() {
        OptionSet options = options();
        MutableOptionValues values = new MutableOptionValues(options,
                Map.of("BLOOM", "1", "SHADOWS", "0"));

        assertEquals(OptionalBoolean.TRUE, values.getBooleanValue("BLOOM"));
        assertEquals(OptionalBoolean.FALSE, values.getBooleanValue("SHADOWS"));
    }

    @Test
    void numericSpellingsLandInThePendingView() {
        OptionSet options = options();
        PendingOptionValues pending = new PendingOptionValues(
                new MutableOptionValues(options, Map.of()),
                Map.of("BLOOM", "1", "SHADOWS", "0"));

        assertEquals(OptionalBoolean.TRUE, pending.getBooleanValue("BLOOM"));
        assertEquals(OptionalBoolean.FALSE, pending.getBooleanValue("SHADOWS"));
    }

    @Test
    void otherNumbersStayInvalid() {
        OptionSet options = options();
        MutableOptionValues values = new MutableOptionValues(options,
                Map.of("BLOOM", "2", "SHADOWS", "-1"));

        assertEquals(OptionalBoolean.DEFAULT, values.getBooleanValue("BLOOM"));
        assertEquals(OptionalBoolean.DEFAULT, values.getBooleanValue("SHADOWS"));
    }
}
