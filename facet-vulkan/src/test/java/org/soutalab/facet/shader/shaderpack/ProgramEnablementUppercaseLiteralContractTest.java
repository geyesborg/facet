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
 * A {@code program.<dim>/<name>.enabled} literal written in any case
 * ({@code TRUE}, {@code True}, {@code FALSE}) is the boolean, not an
 * undeclared option name that keeps the gate closed.
 */
class ProgramEnablementUppercaseLiteralContractTest {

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
    void uppercaseLiteralsMeanTheBoolean() {
        assertTrue(ProgramEnablement.evaluate("TRUE", values(Map.of())));
        assertTrue(ProgramEnablement.evaluate("True", values(Map.of())));
        assertFalse(ProgramEnablement.evaluate("FALSE", values(Map.of())));
        assertFalse(ProgramEnablement.evaluate("False", values(Map.of())));
    }

    @Test
    void uppercaseLiteralsComposeAndCompare() {
        assertTrue(ProgramEnablement.evaluate("MOTION_BLUR == TRUE",
                values(Map.of("MOTION_BLUR", true))));
        assertFalse(ProgramEnablement.evaluate("MOTION_BLUR == TRUE",
                values(Map.of("MOTION_BLUR", false))));
        assertTrue(ProgramEnablement.evaluate("!FALSE && TRUE", values(Map.of())));
        assertFalse(ProgramEnablement.evaluate("TRUE && FALSE", values(Map.of())));
    }

    @Test
    void optionNamesAndGarbageAreUnchanged() {
        assertTrue(ProgramEnablement.evaluate("MOTION_BLUR",
                values(Map.of("MOTION_BLUR", true))));
        assertFalse(ProgramEnablement.evaluate("TRUEX", values(Map.of())));
        assertFalse(ProgramEnablement.evaluate("UNDEFINED_LEVEL", values(Map.of())));
    }
}
