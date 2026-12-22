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
 * A {@code program.<dim>/<name>.enabled} gate separates on ASCII
 * whitespace only: a Unicode space or an FS-GS-RS-US control is not a
 * separator, so a gate written with one is malformed and keeps its
 * program off instead of opening on a spelling no properties file
 * can mean.
 */
class ProgramEnablementUnicodeWhitespaceContractTest {

    private static OptionValues values() {
        OptionSet empty = OptionSet.builder().build();
        Map<String, Boolean> booleans = Map.of("FXAA", true);
        Map<String, String> strings = Map.of("QUALITY", "1", "PADDED", "\u001c1");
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
    void unicodeAndControlSeparatorsKeepTheGateOff() {
        assertFalse(ProgramEnablement.evaluate("QUALITY\u2003==\u20031", values()));
        assertFalse(ProgramEnablement.evaluate("QUALITY\u3000==\u30001", values()));
        assertFalse(ProgramEnablement.evaluate("FXAA\u2028&& true", values()));
        assertFalse(ProgramEnablement.evaluate("QUALITY\u001c== 1", values()));
        assertFalse(ProgramEnablement.evaluate("QUALITY ==\u001f1", values()));
    }

    @Test
    void unicodeAndControlPaddingKeepsTheGateOff() {
        assertFalse(ProgramEnablement.evaluate("\u001ctrue", values()));
        assertFalse(ProgramEnablement.evaluate("\u001c", values()));
        assertFalse(ProgramEnablement.evaluate("\u2003true", values()));
        assertFalse(ProgramEnablement.evaluate("PADDED == 1", values()));
    }

    @Test
    void asciiWhitespaceGatesAreUnchanged() {
        assertTrue(ProgramEnablement.evaluate("QUALITY == 1", values()));
        assertTrue(ProgramEnablement.evaluate("QUALITY\t==\t1", values()));
        assertTrue(ProgramEnablement.evaluate("QUALITY\u000b==\f1", values()));
        assertTrue(ProgramEnablement.evaluate(" FXAA && true ", values()));
        assertFalse(ProgramEnablement.evaluate("false", values()));
        assertFalse(ProgramEnablement.evaluate("NOPE == 1", values()));
    }
}
