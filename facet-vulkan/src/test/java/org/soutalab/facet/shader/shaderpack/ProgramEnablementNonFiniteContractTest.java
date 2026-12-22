package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.shaderpack.option.OptionSet;
import org.soutalab.facet.shader.shaderpack.option.values.ImmutableOptionValues;
import org.soutalab.facet.shader.shaderpack.option.values.MutableOptionValues;
import org.soutalab.facet.shader.shaderpack.option.values.OptionValues;

/**
 * A non-finite gate number must not open a program gate: an overflowing
 * literal ({@code 1e999}) parsed to Infinity and read as truthy bare and
 * won comparisons, and a string option holding {@code NaN}/{@code Infinity}
 * did the same through the option lookup. Malformed gates keep their
 * program off; finite gates are unchanged.
 */
class ProgramEnablementNonFiniteContractTest {

    private static OptionValues values(Map<String, String> strings) {
        OptionSet empty = OptionSet.builder().build();
        return new OptionValues() {
            @Override
            public OptionalBoolean getBooleanValue(String name) {
                return OptionalBoolean.DEFAULT;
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
    void nonFiniteGateNumbersKeepProgramOff() {
        OptionValues empty = values(Map.of());
        assertFalse(ProgramEnablement.evaluate("1e999", empty));
        assertFalse(ProgramEnablement.evaluate("1e999 > 0", empty));
        assertFalse(ProgramEnablement.evaluate("-1e999 < 0", empty));
        assertFalse(ProgramEnablement.evaluate("!1e999", empty));

        OptionValues nan = values(Map.of("QUALITY", "NaN"));
        assertFalse(ProgramEnablement.evaluate("QUALITY", nan));
        assertFalse(ProgramEnablement.evaluate("QUALITY > 0", nan));

        OptionValues infinity = values(Map.of("QUALITY", "Infinity"));
        assertFalse(ProgramEnablement.evaluate("QUALITY", infinity));
        assertFalse(ProgramEnablement.evaluate("QUALITY > 0", infinity));
    }

    @Test
    void finiteGateNumbersUnchanged() {
        OptionValues empty = values(Map.of());
        assertTrue(ProgramEnablement.evaluate("1e2 > 0", empty));
        assertTrue(ProgramEnablement.evaluate("2", empty));
        assertFalse(ProgramEnablement.evaluate("0", empty));

        OptionValues quality = values(Map.of("QUALITY", "2"));
        assertTrue(ProgramEnablement.evaluate("QUALITY == 2", quality));
        assertTrue(ProgramEnablement.evaluate("QUALITY", quality));
    }
}
