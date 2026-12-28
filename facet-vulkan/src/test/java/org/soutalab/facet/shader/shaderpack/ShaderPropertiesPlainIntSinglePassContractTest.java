package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

import org.junit.jupiter.api.Test;

/**
 * {@code parsePlainInt} accumulates the token in its ASCII-digit
 * validation scan instead of rescanning with {@code Integer.parseInt}.
 * Rulings are unchanged: plain and leading-zero forms parse, both int
 * bounds land, a leading {@code +} or a non-digit anywhere refuses as
 * not plain (even after digits that already overflow), and only an
 * all-digit overflow refuses with {@code parseInt}'s own message. The
 * helper is private, so it is invoked reflectively - the same test
 * then also runs against the pre-change body.
 */
class ShaderPropertiesPlainIntSinglePassContractTest {

    private static int plainInt(String text) throws Exception {
        Method method = ShaderProperties.class.getDeclaredMethod("parsePlainInt", String.class);
        method.setAccessible(true);
        try {
            return (Integer) method.invoke(null, text);
        } catch (InvocationTargetException e) {
            if (e.getCause() instanceof NumberFormatException nfe) {
                throw nfe;
            }
            throw e;
        }
    }

    @Test
    void plainFormsAndBoundsUnchanged() throws Exception {
        assertEquals(3, plainInt("3"));
        assertEquals(3, plainInt("03"));
        assertEquals(1920, plainInt("0000001920"));
        assertEquals(-1, plainInt("-1"));
        assertEquals(0, plainInt("-0"));
        assertEquals(Integer.MAX_VALUE, plainInt("2147483647"));
        assertEquals(Integer.MIN_VALUE, plainInt("-2147483648"));
        assertEquals(Integer.MAX_VALUE, plainInt("00000000002147483647"));
    }

    @Test
    void nonDigitRefusesAsNotPlainEvenAfterOverflow() {
        for (String text : new String[] {"", "-", "+3", "--3", "3.0", "12a",
                "9999999999x", "-9999999999x", "٣", "５１２"}) {
            NumberFormatException e = assertThrows(NumberFormatException.class,
                    () -> plainInt(text), text);
            assertEquals("not a plain integer: " + text, e.getMessage(), text);
        }
    }

    @Test
    void allDigitOverflowKeepsParseIntMessage() {
        for (String text : new String[] {"2147483648", "-2147483649",
                "9999999999", "00000000002147483648"}) {
            NumberFormatException e = assertThrows(NumberFormatException.class,
                    () -> plainInt(text), text);
            assertEquals("For input string: \"" + text + "\"", e.getMessage(), text);
        }
    }
}
