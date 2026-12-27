package org.soutalab.facet.forge.splash.cls;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

/**
 * Splash function parameters are scanned in place in the declaration
 * instead of splitting it into a parameter array, stripping a copy of
 * each parameter, and splitting that copy again to keep its last word.
 * The rulings are the split form's exactly: an ASCII-blank declaration
 * and a declaration of commas alone are zero parameters (the limit-0
 * split dropped trailing empty segments), an empty or blank segment
 * anywhere else refuses, and the last ASCII-whitespace-separated word
 * of each parameter is its name.
 */
class ClsScreenFunctionParamsInPlaceScanContractTest {

    @Test
    void blankAndCommaOnlyDeclarationsAreZeroParameters() {
        assertEquals(List.of(), ClsScreen.parseFunctionParams(""));
        assertEquals(List.of(), ClsScreen.parseFunctionParams(" \t\r\n"));
        assertEquals(List.of(), ClsScreen.parseFunctionParams(","));
        assertEquals(List.of(), ClsScreen.parseFunctionParams(",,"));
        assertEquals(List.of("x"), ClsScreen.parseFunctionParams("int x,"));
        assertEquals(List.of("x"), ClsScreen.parseFunctionParams("int x,,"));
    }

    @Test
    void lastWordOfEachParameterIsItsName() {
        assertEquals(List.of("x"), ClsScreen.parseFunctionParams("x"));
        assertEquals(List.of("_x1", "y2"),
                ClsScreen.parseFunctionParams("int _x1, String  y2"));
        assertEquals(List.of("x", "y"),
                ClsScreen.parseFunctionParams("unsigned long x, int y"));
        assertEquals(List.of("x", "y"),
                ClsScreen.parseFunctionParams("\tint\tx\u000b, \fString y\r"));
        String thirtyTwo = IntStream.range(0, 32)
                .mapToObj(i -> "int p" + i).collect(Collectors.joining(", "));
        assertEquals(32, ClsScreen.parseFunctionParams(thirtyTwo).size());
    }

    @Test
    void emptyBlankDuplicateAndInvalidParametersRefuse() {
        for (String declaration : List.of(
                ", int y", ", ", " , ", "int x,, int y", "int x, , int y",
                "int x, int x", "int 9x", "int 9x,", "int x-y",
                "\u2003x", "int x\u2003", "\u001cx", "\u2003")) {
            assertThrows(IllegalArgumentException.class,
                    () -> ClsScreen.parseFunctionParams(declaration), declaration);
        }
        String thirtyThree = IntStream.range(0, 33)
                .mapToObj(i -> "int p" + i).collect(Collectors.joining(", "));
        assertThrows(IllegalArgumentException.class,
                () -> ClsScreen.parseFunctionParams(thirtyThree));
    }
}
