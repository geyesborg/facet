package org.soutalab.facet.vulkan.shader;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

import org.junit.jupiter.api.Test;

/**
 * Contract for perf seat 485 under #1822: {@link ModGlslTranslator} read a
 * layout constant by copying its digits out of the token (twice for hex)
 * and a matrix dimension by copying the type body out, only to parse those
 * copies. Both now read bounds in place. Every spelling and refusal is the
 * one the copied parse ruled: decimal, hex and octal layout values with an
 * optional {@code u} suffix, signed hex, invalid octal, overflow at each
 * radix, empty digit runs, and the non-ASCII digits {@code Integer.parseInt}
 * accepts; matrix columns/rows for square, non-square and double types.
 */
class ModGlslLayoutBoundsParseContractTest {

    @Test
    void layoutValuesKeepTheirWrittenRadixAndSuffix() {
        assertEquals(12, ModGlslTranslator.layoutQualifierValue("12"));
        assertEquals(12, ModGlslTranslator.layoutQualifierValue("12u"));
        assertEquals(12, ModGlslTranslator.layoutQualifierValue("12U"));
        assertEquals(0, ModGlslTranslator.layoutQualifierValue("0"));
        assertEquals(0, ModGlslTranslator.layoutQualifierValue("0u"));
        assertEquals(16, ModGlslTranslator.layoutQualifierValue("0x10"));
        assertEquals(255, ModGlslTranslator.layoutQualifierValue("0XfF"));
        assertEquals(16, ModGlslTranslator.layoutQualifierValue("0x10u"));
        assertEquals(16, ModGlslTranslator.layoutQualifierValue("0x+10"));
        assertEquals(-16, ModGlslTranslator.layoutQualifierValue("0x-10"));
        assertEquals(8, ModGlslTranslator.layoutQualifierValue("010"));
        assertEquals(8, ModGlslTranslator.layoutQualifierValue("010u"));
        assertEquals(511, ModGlslTranslator.layoutQualifierValue("0777"));
        assertEquals(Integer.MAX_VALUE, ModGlslTranslator.layoutQualifierValue("2147483647"));
        assertEquals(Integer.MAX_VALUE, ModGlslTranslator.layoutQualifierValue("0x7fffffff"));
        assertEquals(Integer.MAX_VALUE, ModGlslTranslator.layoutQualifierValue("017777777777"));
        // The non-ASCII digits Integer.parseInt accepts keep their value.
        assertEquals(12, ModGlslTranslator.layoutQualifierValue("١٢"));
    }

    @Test
    void layoutRefusalsNameOnlyTheDigitSpan() {
        assertRefuses("08", "For input string: \"08\" under radix 8");
        assertRefuses("09", "For input string: \"09\" under radix 8");
        assertRefuses("0x", "For input string: \"\" under radix 16");
        assertRefuses("0xu", "For input string: \"\" under radix 16");
        assertRefuses("u", "For input string: \"\"");
        assertRefuses("", "For input string: \"\"");
        assertRefuses("2147483648", "For input string: \"2147483648\"");
        assertRefuses("0x80000000", "For input string: \"80000000\" under radix 16");
        assertRefuses("020000000000", "For input string: \"020000000000\" under radix 8");
        assertRefuses("1u2", "For input string: \"1u2\"");
        assertRefuses("+", "For input string: \"+\"");
    }

    @Test
    void matrixDimensionsReadFromTheTypeName() throws Exception {
        assertEquals(3, matrix("matrixColumns", "mat3"));
        assertEquals(3, matrix("matrixRows", "mat3"));
        assertEquals(3, matrix("matrixColumns", "mat3x4"));
        assertEquals(4, matrix("matrixRows", "mat3x4"));
        assertEquals(4, matrix("matrixColumns", "dmat4x3"));
        assertEquals(3, matrix("matrixRows", "dmat4x3"));
        assertEquals(2, matrix("matrixColumns", "dmat2"));
        assertEquals(10, matrix("matrixColumns", "mat10x10"));
        assertEquals(10, matrix("matrixRows", "mat10x10"));
    }

    private static void assertRefuses(String token, String message) {
        NumberFormatException refusal = assertThrows(NumberFormatException.class,
                () -> ModGlslTranslator.layoutQualifierValue(token), token);
        assertEquals(message, refusal.getMessage(), token);
    }

    private static int matrix(String name, String type) throws Exception {
        Method method = ModGlslTranslator.class.getDeclaredMethod(name, String.class);
        method.setAccessible(true);
        try {
            return (Integer) method.invoke(null, type);
        } catch (InvocationTargetException e) {
            throw (Exception) e.getCause();
        }
    }
}
