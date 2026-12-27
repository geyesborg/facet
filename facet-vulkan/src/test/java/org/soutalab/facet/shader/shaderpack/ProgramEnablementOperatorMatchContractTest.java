package org.soutalab.facet.shader.shaderpack;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.shaderpack.option.OptionSet;
import org.soutalab.facet.shader.shaderpack.option.values.ImmutableOptionValues;
import org.soutalab.facet.shader.shaderpack.option.values.MutableOptionValues;
import org.soutalab.facet.shader.shaderpack.option.values.OptionValues;

import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A comparison operator in a {@code program.<dim>/<name>.enabled}
 * gate is matched by char instead of through a fresh operator array
 * and a startsWith per candidate: the six operators rule exactly as
 * before, the two-character forms win over the one-character ones,
 * and a lone {@code =} or {@code !} is still no operator, so the
 * gate stays malformed and off.
 */
class ProgramEnablementOperatorMatchContractTest {

    private static OptionValues values() {
        OptionSet empty = OptionSet.builder().build();
        Map<String, Boolean> booleans = Map.of("FXAA", true, "RETRO_FILTER", false);
        Map<String, String> strings = Map.of("QUALITY", "2");
        return new OptionValues() {
            @Override
            public OptionalBoolean getBooleanValue(String name) {
                Boolean value = booleans.get(name);
                return value == null ? OptionalBoolean.DEFAULT
                        : value ? OptionalBoolean.TRUE : OptionalBoolean.FALSE;
            }

            @Override
            public Optional<String> getStringValue(String name) {
                return Optional.ofNullable(strings.get(name));
            }

            @Override
            public int getOptionsChanged() {
                return 0;
            }

            @Override
            public MutableOptionValues mutableCopy() {
                throw new UnsupportedOperationException();
            }

            @Override
            public ImmutableOptionValues toImmutable() {
                throw new UnsupportedOperationException();
            }

            @Override
            public OptionSet getOptionSet() {
                return empty;
            }
        };
    }

    @Test
    void sixOperatorsRuleAsWritten() {
        OptionValues values = values();
        assertTrue(ProgramEnablement.evaluate("QUALITY == 2", values));
        assertFalse(ProgramEnablement.evaluate("QUALITY == 3", values));
        assertTrue(ProgramEnablement.evaluate("QUALITY != 3", values));
        assertFalse(ProgramEnablement.evaluate("QUALITY != 2", values));
        assertTrue(ProgramEnablement.evaluate("QUALITY <= 2", values));
        assertFalse(ProgramEnablement.evaluate("QUALITY <= 1", values));
        assertTrue(ProgramEnablement.evaluate("QUALITY >= 2", values));
        assertFalse(ProgramEnablement.evaluate("QUALITY >= 3", values));
        assertTrue(ProgramEnablement.evaluate("QUALITY < 3", values));
        assertFalse(ProgramEnablement.evaluate("QUALITY < 2", values));
        assertTrue(ProgramEnablement.evaluate("QUALITY > 1", values));
        assertFalse(ProgramEnablement.evaluate("QUALITY > 2", values));
        assertTrue(ProgramEnablement.evaluate("QUALITY==2", values));
        assertTrue(ProgramEnablement.evaluate("2<=QUALITY", values));
        assertTrue(ProgramEnablement.evaluate("(QUALITY) >= 2", values));
    }

    @Test
    void bareOperandsProbeWithoutAnOperator() {
        OptionValues values = values();
        assertTrue(ProgramEnablement.evaluate("FXAA", values));
        assertFalse(ProgramEnablement.evaluate("RETRO_FILTER", values));
        assertTrue(ProgramEnablement.evaluate("FXAA && !RETRO_FILTER", values));
        assertTrue(ProgramEnablement.evaluate("QUALITY", values));
        assertFalse(ProgramEnablement.evaluate("UNDEFINED", values));
    }

    @Test
    void loneEqualsAndBangAreNoOperator() {
        OptionValues values = values();
        assertFalse(ProgramEnablement.evaluate("QUALITY = 2", values));
        assertFalse(ProgramEnablement.evaluate("QUALITY ! 2", values));
        assertFalse(ProgramEnablement.evaluate("QUALITY =", values));
        assertFalse(ProgramEnablement.evaluate("QUALITY !", values));
        assertFalse(ProgramEnablement.evaluate("QUALITY ==", values));
        assertFalse(ProgramEnablement.evaluate("QUALITY !=", values));
        assertFalse(ProgramEnablement.evaluate("QUALITY <=", values));
        assertFalse(ProgramEnablement.evaluate("QUALITY <", values));
    }

    @Test
    void operatorLookalikeRunsStayMalformed() {
        OptionValues values = values();
        assertFalse(ProgramEnablement.evaluate("QUALITY === 2", values));
        assertFalse(ProgramEnablement.evaluate("QUALITY <== 2", values));
        assertFalse(ProgramEnablement.evaluate("QUALITY >== 2", values));
        assertFalse(ProgramEnablement.evaluate("QUALITY <<= 2", values));
        assertFalse(ProgramEnablement.evaluate("QUALITY >>= 2", values));
        assertFalse(ProgramEnablement.evaluate("QUALITY <> 2", values));
        assertFalse(ProgramEnablement.evaluate("QUALITY >< 2", values));
        assertFalse(ProgramEnablement.evaluate("QUALITY =< 2", values));
        assertFalse(ProgramEnablement.evaluate("QUALITY => 2", values));
        assertTrue(ProgramEnablement.evaluate("UNDEFINED != 2", values));
        assertFalse(ProgramEnablement.evaluate("UNDEFINED == 2", values));
        assertFalse(ProgramEnablement.evaluate("UNDEFINED < 2", values));
        assertFalse(ProgramEnablement.evaluate("UNDEFINED >= 2", values));
    }
}
