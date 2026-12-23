package org.soutalab.facet.shader.stareval.parser;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.parsing.IrisOptions;
import org.soutalab.facet.shader.stareval.exception.ParseException;

/**
 * An expression ending in a lone {@code =} or {@code !} is a dual-only
 * operator ({@code ==}, {@code !=}) cut off by the end of the input:
 * the resolver read a second character that is not there and escaped
 * as {@code StringIndexOutOfBoundsException} instead of the
 * {@link ParseException} every other incomplete form refuses with
 * ({@code 1 <}, {@code 1 &}, {@code 1 ==}). Complete equality
 * operators and wrong-second-character forms are unchanged.
 */
class StarevalIncompleteEqualityOperatorContractTest {

    private static void assertRefused(String input) {
        assertThrows(ParseException.class, () -> Parser.parse(input, IrisOptions.options), input);
    }

    @Test
    void loneEqualityOperatorAtEndIsRefused() {
        assertRefused("1 =");
        assertRefused("1 !");
        assertRefused("a =");
        assertRefused("a !");
        assertRefused("(1 =");
        assertRefused("f(1) !");
    }

    @Test
    void neighbouringFormsAreUnchanged() throws ParseException {
        assertNotNull(Parser.parse("1 == 2", IrisOptions.options));
        assertNotNull(Parser.parse("1 != 2", IrisOptions.options));
        assertNotNull(Parser.parse("a == b", IrisOptions.options));
        assertRefused("1 ==");
        assertRefused("1 !=");
        assertRefused("1 =x");
        assertRefused("1 !x");
        assertRefused("1 = ");
        assertRefused("1 <");
        assertRefused("1 &");
    }
}
