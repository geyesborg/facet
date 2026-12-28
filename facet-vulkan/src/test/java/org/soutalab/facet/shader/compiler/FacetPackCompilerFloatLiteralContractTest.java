package org.soutalab.facet.shader.compiler;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * Perf seat 522 (under #1822): the baked alpha-test reference was
 * spelled out through {@code new BigDecimal(Float.toString(value))
 * .toPlainString()} for every program whose fragment carries the
 * injected seat. {@code floatLiteral} now reads that spelling off
 * the {@code Float.toString} token in place. Every case pins the
 * exact old BigDecimal ruling, including the dropped sign on -0.0,
 * the trailing mantissa zeros its scale kept (1.0E-4 is 0.00010,
 * not 0.0001), and the ".0" the GLSL literal needs once the scale
 * runs out (1.0E7 is 10000000.0).
 */
class FacetPackCompilerFloatLiteralContractTest {

    @Test
    void plainTokensKeepTheirSpelling() {
        assertEquals("0.0", FacetPackCompiler.floatLiteral(0.0f));
        assertEquals("0.0", FacetPackCompiler.floatLiteral(-0.0f),
                "BigDecimal dropped the sign on negative zero");
        assertEquals("0.1", FacetPackCompiler.floatLiteral(0.1f),
                "the usual alpha-test reference");
        assertEquals("0.5", FacetPackCompiler.floatLiteral(0.5f));
        assertEquals("-1.0", FacetPackCompiler.floatLiteral(-1.0f));
        assertEquals("0.001", FacetPackCompiler.floatLiteral(0.001f),
                "the smallest plain small value keeps its point");
        assertEquals("9999999.0", FacetPackCompiler.floatLiteral(9999999.0f),
                "the largest plain integer value keeps its point");
        assertEquals("123456.79", FacetPackCompiler.floatLiteral(123456.789f));
    }

    @Test
    void nonFiniteValuesStillBakeAsZero() {
        assertEquals("0.0", FacetPackCompiler.floatLiteral(Float.NaN));
        assertEquals("0.0", FacetPackCompiler.floatLiteral(Float.POSITIVE_INFINITY));
        assertEquals("0.0", FacetPackCompiler.floatLiteral(Float.NEGATIVE_INFINITY));
    }

    @Test
    void exponentTokensShiftThePoint() {
        assertEquals("0.00010", FacetPackCompiler.floatLiteral(0.0001f),
                "trailing mantissa zero keeps its place");
        assertEquals("-0.000123", FacetPackCompiler.floatLiteral(-1.23e-4f));
        assertEquals("0.00000010", FacetPackCompiler.floatLiteral(1.0e-7f));
        assertEquals("10000000.0", FacetPackCompiler.floatLiteral(10000000.0f),
                "the literal gains its point once the scale runs out");
        assertEquals("12300000.0", FacetPackCompiler.floatLiteral(1.23e7f));
        assertEquals("-4500000000.0", FacetPackCompiler.floatLiteral(-4.5e9f));
    }

    @Test
    void extremeExponentsExpandInFull() {
        String huge = FacetPackCompiler.floatLiteral(Float.MAX_VALUE);
        assertEquals("340282350000000000000000000000000000000.0", huge);
        String tiny = FacetPackCompiler.floatLiteral(Float.MIN_VALUE);
        assertEquals(48, tiny.length());
        assertTrue(tiny.startsWith("0.0000000000000000"));
        assertTrue(tiny.endsWith("14"), "the 1.4 mantissa digits land at the end");
        String minNormal = FacetPackCompiler.floatLiteral(Float.MIN_NORMAL);
        assertEquals("0.000000000000000000000000000000000000011754944", minNormal);
    }
}
