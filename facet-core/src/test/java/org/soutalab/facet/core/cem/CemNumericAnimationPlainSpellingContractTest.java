package org.soutalab.facet.core.cem;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * Perf seat 521 (under #1822): a numeric animation value was spelled
 * out through {@code new BigDecimal(Double.toString(value))
 * .toPlainString()} on every numeric entry while parsing a CEM model.
 * {@code plainDecimalSpelling} now reads that spelling off the
 * {@code Double.toString} token in place. Every case pins the exact
 * old BigDecimal ruling, including the dropped sign on -0.0 and the
 * trailing mantissa zeros its scale kept (1.0E-4 is 0.00010, not
 * 0.0001; 1.0E7 is 10000000 with no point).
 */
class CemNumericAnimationPlainSpellingContractTest {

    @Test
    void plainTokensKeepTheirSpelling() {
        assertEquals("0.0", CemModelParser.plainDecimalSpelling(0.0));
        assertEquals("0.0", CemModelParser.plainDecimalSpelling(-0.0),
                "BigDecimal dropped the sign on negative zero");
        assertEquals("1.0", CemModelParser.plainDecimalSpelling(1.0));
        assertEquals("-1.0", CemModelParser.plainDecimalSpelling(-1.0));
        assertEquals("0.5", CemModelParser.plainDecimalSpelling(0.5));
        assertEquals("-2.25", CemModelParser.plainDecimalSpelling(-2.25));
        assertEquals("0.001", CemModelParser.plainDecimalSpelling(0.001),
                "the smallest plain small value keeps its point");
        assertEquals("9999999.0", CemModelParser.plainDecimalSpelling(9999999.0),
                "the largest plain integer value keeps its point");
        assertEquals("0.1", CemModelParser.plainDecimalSpelling(0.1));
        assertEquals("3.141592653589793",
                CemModelParser.plainDecimalSpelling(3.141592653589793));
    }

    @Test
    void exponentTokensShiftThePoint() {
        assertEquals("0.00010", CemModelParser.plainDecimalSpelling(0.0001),
                "trailing mantissa zero keeps its place");
        assertEquals("-0.000123", CemModelParser.plainDecimalSpelling(-1.23e-4));
        assertEquals("10000000", CemModelParser.plainDecimalSpelling(10000000.0),
                "no point once the scale runs out");
        assertEquals("12300000", CemModelParser.plainDecimalSpelling(1.23e7));
        assertEquals("-4500000000", CemModelParser.plainDecimalSpelling(-4.5e9));
        assertEquals("123456789.12345679",
                CemModelParser.plainDecimalSpelling(123456789.123456789));
    }

    @Test
    void extremeExponentsExpandInFull() {
        String huge = CemModelParser.plainDecimalSpelling(1e300);
        assertEquals(301, huge.length());
        assertTrue(huge.startsWith("1000000000000000"));
        assertTrue(huge.endsWith("0000000000000000"));
        String tiny = CemModelParser.plainDecimalSpelling(Double.MIN_VALUE);
        assertEquals(327, tiny.length());
        assertTrue(tiny.startsWith("0.0000000000000000"));
        assertTrue(tiny.endsWith("49"), "the 4.9 mantissa digits land at the end");
        String max = CemModelParser.plainDecimalSpelling(Double.MAX_VALUE);
        assertEquals(309, max.length());
        assertTrue(max.startsWith("17976931348623157"));
    }
}
