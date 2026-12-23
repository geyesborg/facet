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
 * Gate identifiers and numeric literals in a
 * {@code program.<dim>/<name>.enabled} value are ASCII, but the
 * identifier scan gated on {@code Character.isLetterOrDigit}, which
 * also accepts Unicode letters and decimal digits: a declared name
 * with one glued on scanned as one longer undeclared identifier, so
 * {@code !MOTION_BLURé}, {@code MOTION_BLURé != true} and
 * {@code !defined(MOTION_BLURé)} opened the gate. With ASCII scans
 * the glued character is trailing garbage and the gate stays off,
 * like a Unicode space in the gate.
 */
class ProgramEnablementUnicodeIdentifierContractTest {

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
    void unicodeGluedNameDoesNotOpenTheGate() {
        OptionValues on = values(Map.of("MOTION_BLUR", true));
        assertFalse(ProgramEnablement.evaluate("!MOTION_BLURé", on));
        assertFalse(ProgramEnablement.evaluate("MOTION_BLURé != true", on));
        assertFalse(ProgramEnablement.evaluate("!defined(MOTION_BLURé)", on));
        assertFalse(ProgramEnablement.evaluate("MOTION_BLUR٢ != true", on));
        assertFalse(ProgramEnablement.evaluate("éMOTION_BLUR != true", on));
        assertFalse(ProgramEnablement.evaluate("-éMOTION_BLUR != true", on));
        assertFalse(ProgramEnablement.evaluate("!falseé", on));
        // A Unicode-digit literal was already refused and stays refused.
        assertFalse(ProgramEnablement.evaluate("MOTION_BLUR == ٢", on));
        assertFalse(ProgramEnablement.evaluate("!٢", on));
    }

    @Test
    void asciiGatesAreUnchanged() {
        OptionValues on = values(Map.of("MOTION_BLUR", true));
        assertTrue(ProgramEnablement.evaluate("MOTION_BLUR", on));
        assertFalse(ProgramEnablement.evaluate("!MOTION_BLUR", on));
        assertTrue(ProgramEnablement.evaluate("MOTION_BLUR == true", on));
        assertTrue(ProgramEnablement.evaluate("defined(MOTION_BLUR)", on));
        assertTrue(ProgramEnablement.evaluate("MOTION_BLUR == 1", on));
        assertTrue(ProgramEnablement.evaluate("-MOTION_BLUR == -1", on));
        assertTrue(ProgramEnablement.evaluate("1e2 == 100", on));
        assertTrue(ProgramEnablement.evaluate("1.0f == 1", on));
        assertTrue(ProgramEnablement.evaluate(".5 == 0.5", on));
        // An undeclared ASCII name keeps its existing reading.
        assertTrue(ProgramEnablement.evaluate("UNDEFINED != true", on));
        assertTrue(ProgramEnablement.evaluate("!UNDEFINED", on));
    }
}
