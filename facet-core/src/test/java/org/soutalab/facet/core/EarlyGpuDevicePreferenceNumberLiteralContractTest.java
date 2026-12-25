package org.soutalab.facet.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

/**
 * Contract for the hand-scanned JSON number check in
 * {@link EarlyGpuDevicePreference#parse}: skipping a literal in another
 * section must accept exactly the numbers the old per-literal
 * {@code String.matches} regex accepted, and refuse everything else as
 * malformed (no preference), so the boot-time config scan compiles no
 * regex per skipped number.
 */
class EarlyGpuDevicePreferenceNumberLiteralContractTest {

    private static final Pattern OLD_REGEX =
            Pattern.compile("-?(0|[1-9][0-9]*)(\\.[0-9]+)?([eE][+-]?[0-9]+)?");

    private static String parseWithSkippedLiteral(String literal) {
        return EarlyGpuDevicePreference.parse(
                "{\"other\":{\"value\":" + literal
                        + "},\"presentation\":{\"gpu_device\":\"integrated\"}}");
    }

    @Test
    void skippedLiteralsMatchTheOldRegexOracle() {
        String[] literals = {
            "0", "-0", "1", "-1", "123456789", "0.5", "-0.5", "10.25",
            "1e10", "1E10", "1e+10", "1e-10", "-2.5E-3", "0e0", "9007199254740993",
            "01", "00", "-01", "1.", ".5", "-.5", "1e", "1e+", "1e-", "1e1.5",
            "+1", "-", "--1", "1a", "a1", "0x10", "1_000", "NaN", "Infinity",
            "-Infinity", "1..5", "1.5e2e3", "tru", "nul", "falsey", "0b1"
        };
        for (String literal : literals) {
            if (OLD_REGEX.matcher(literal).matches()) {
                assertEquals("integrated", parseWithSkippedLiteral(literal), literal);
            } else {
                assertNull(parseWithSkippedLiteral(literal), literal);
            }
        }
    }

    @Test
    void keywordLiteralsStillSkip() {
        for (String literal : new String[] {"true", "false", "null"}) {
            assertEquals("integrated", parseWithSkippedLiteral(literal), literal);
        }
    }

    @Test
    void numbersInArraysAndNestedObjectsStillSkip() {
        assertEquals("integrated", EarlyGpuDevicePreference.parse(
                "{\"other\":[1,-2.5,3e4,{\"deep\":0.125}],"
                        + "\"presentation\":{\"gpu_device\":\"integrated\"}}"));
        assertNull(EarlyGpuDevicePreference.parse(
                "{\"other\":[1,01],\"presentation\":{\"gpu_device\":\"integrated\"}}"));
    }
}
