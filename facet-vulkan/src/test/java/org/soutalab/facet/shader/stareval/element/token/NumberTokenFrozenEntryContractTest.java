package org.soutalab.facet.shader.stareval.element.token;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A built {@link NumberToken} always carries a real number string: a null
 * number is refused by name at construction instead of slipping through to
 * the resolver as a silent null.
 */
class NumberTokenFrozenEntryContractTest {

    @Test
    void nullNumberIsRefusedByName() {
        NullPointerException e = assertThrows(NullPointerException.class,
                () -> new NumberToken(null));
        assertTrue(e.getMessage().contains("number"), e.getMessage());
    }

    @Test
    void ordinaryNumberStaysLegal() {
        NumberToken token = new NumberToken("1.5");
        assertEquals("1.5", token.getNumber());
        assertEquals("Number{1.5}", token.toString());
    }
}
