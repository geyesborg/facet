package org.soutalab.facet.forge.splash.cls;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * A Unicode or separator-padded function parameter refuses, and a
 * Unicode-only parameter list is not zero parameters, instead of
 * {@code String.strip}/{@code String.isBlank} removing the pad so the
 * parameter is accepted canonical.
 */
class ClsScreenFunctionParamsUnicodePaddedContractTest {

    @Test
    void unicodeAndSeparatorPaddedParametersRefuse() {
        for (String declaration : List.of(
                "\u2003x", "int x\u2003", "\u001cx", "x\u001d", "\u2003")) {
            assertThrows(IllegalArgumentException.class,
                    () -> ClsScreen.parseFunctionParams(declaration), declaration);
        }
    }

    @Test
    void canonicalAndAsciiPaddedParametersAreUnchanged() {
        assertEquals(List.of(), ClsScreen.parseFunctionParams(""));
        assertEquals(List.of(), ClsScreen.parseFunctionParams(" \t"));
        assertEquals(List.of("x"), ClsScreen.parseFunctionParams("x"));
        assertEquals(List.of("x"), ClsScreen.parseFunctionParams("int x"));
        assertEquals(List.of("x", "y"),
                ClsScreen.parseFunctionParams(" \tint x\t , \u000b\fString y\r "));
        assertEquals("x", ClsScreen.asciiStrip("\u000b\fx\f\r"));
        assertEquals("\u2003", ClsScreen.asciiStrip("\u2003"));
    }
}
