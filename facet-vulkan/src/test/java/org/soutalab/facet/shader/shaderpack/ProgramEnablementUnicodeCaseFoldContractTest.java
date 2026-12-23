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
 * The {@code program.<dim>/<name>.enabled} literals are ASCII
 * {@code true} / {@code false} recognised in any ASCII case, but a
 * Unicode case-fold spelling (long-s in {@code falſe}) is an
 * undeclared identifier, not the false literal reading as numeric
 * 0 in a comparison.
 */
class ProgramEnablementUnicodeCaseFoldContractTest {

    private static OptionValues values(Map<String, Boolean> booleans) {
        OptionSet empty = OptionSet.builder().build();
        return new OptionValues() {
            @Override
            public OptionalBoolean getBooleanValue(String name) {
                Boolean value = booleans.get(name);
                return value == null ? OptionalBoolean.DEFAULT
                        : value ? OptionalBoolean.TRUE : OptionalBoolean.FALSE;
            }

            @Override
            public Optional<String> getStringValue(String name) {
                return Optional.empty();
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
    void unicodeFoldFalseIsNotTheLiteral() {
        assertFalse(ProgramEnablement.evaluate("falſe == 0", values(Map.of())));
        assertFalse(ProgramEnablement.evaluate("FALſE == 0", values(Map.of())));
        assertFalse(ProgramEnablement.evaluate("falſe", values(Map.of())));
    }

    @Test
    void asciiLiteralsStillMeanTheBoolean() {
        assertTrue(ProgramEnablement.evaluate("TRUE", values(Map.of())));
        assertTrue(ProgramEnablement.evaluate("True", values(Map.of())));
        assertFalse(ProgramEnablement.evaluate("FALSE", values(Map.of())));
        assertTrue(ProgramEnablement.evaluate("false == 0", values(Map.of())));
        assertTrue(ProgramEnablement.evaluate("FALSE == 0", values(Map.of())));
        assertTrue(ProgramEnablement.evaluate("!FALSE && TRUE", values(Map.of())));
        assertTrue(ProgramEnablement.evaluate("MOTION_BLUR == TRUE",
                values(Map.of("MOTION_BLUR", true))));
    }

    @Test
    void undeclaredIdentifiersAreUnchanged() {
        assertFalse(ProgramEnablement.evaluate("UNDEFINED_LEVEL == 0", values(Map.of())));
        assertFalse(ProgramEnablement.evaluate("TRUEX", values(Map.of())));
    }
}
