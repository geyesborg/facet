package org.soutalab.facet.forge.splash.cls;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

/**
 * Splash function-parameter and colour parsing reaches patterns compiled
 * once on {@link ClsScreen} instead of recompiling the same constant
 * expressions for every parameter and element. The rulings are unchanged:
 * the last ASCII-whitespace-separated word of each parameter is its name,
 * names are ASCII identifiers, duplicates and a 33rd parameter refuse, and
 * only an 8-digit hex colour counts as explicit alpha.
 */
class ClsScreenCompiledPatternContractTest {

    @Test
    void parameterNamesKeepTheirRulings() {
        assertEquals(List.of(), ClsScreen.parseFunctionParams(""));
        assertEquals(List.of("x"), ClsScreen.parseFunctionParams("x"));
        assertEquals(List.of("_x1", "y2"),
                ClsScreen.parseFunctionParams("int _x1, String  y2"));
        assertEquals(List.of("x", "y"),
                ClsScreen.parseFunctionParams("\tint\tx\u000b, \fString y\r"));
        String thirtyTwo = IntStream.range(0, 32)
                .mapToObj(i -> "int p" + i).collect(Collectors.joining(", "));
        assertEquals(32, ClsScreen.parseFunctionParams(thirtyTwo).size());
        for (int repeat = 0; repeat < 3; repeat++) {
            assertEquals(List.of("x", "y"),
                    ClsScreen.parseFunctionParams("int x, int y"));
        }
    }

    @Test
    void invalidParameterNamesStillRefuse() {
        for (String declaration : List.of(
                "int 9x", "int x-y", "int \u00e9", "int x, int x",
                "int x,, int y", ", int y")) {
            assertThrows(IllegalArgumentException.class,
                    () -> ClsScreen.parseFunctionParams(declaration), declaration);
        }
        String thirtyThree = IntStream.range(0, 33)
                .mapToObj(i -> "int p" + i).collect(Collectors.joining(", "));
        assertThrows(IllegalArgumentException.class,
                () -> ClsScreen.parseFunctionParams(thirtyThree));
    }

    @Test
    void explicitAlphaKeepsItsRulings() {
        assertTrue(ClsScreen.explicitAlpha("0x80ff0000"));
        assertTrue(ClsScreen.explicitAlpha("0X80FF0000"));
        assertTrue(ClsScreen.explicitAlpha(" 0x80_ff_00_00\t"));
        assertFalse(ClsScreen.explicitAlpha("0xff0000"));
        assertFalse(ClsScreen.explicitAlpha("0x80ff00000"));
        assertFalse(ClsScreen.explicitAlpha("80ff0000"));
        assertFalse(ClsScreen.explicitAlpha("0x80ff00zz"));
        assertFalse(ClsScreen.explicitAlpha(""));
        for (int repeat = 0; repeat < 3; repeat++) {
            assertTrue(ClsScreen.explicitAlpha("0x80ff0000"));
            assertFalse(ClsScreen.explicitAlpha("0xff0000"));
        }
    }
}
