package org.soutalab.facet.shader.stareval.element.token;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A built {@link IdToken} always names a real identifier: a null id is
 * refused by name at construction instead of slipping through to the
 * resolver (and into {@code FunctionCall}) as a silent null.
 */
class IdTokenFrozenEntryContractTest {

    @Test
    void nullIdIsRefusedByName() {
        NullPointerException e = assertThrows(NullPointerException.class,
                () -> new IdToken(null));
        assertTrue(e.getMessage().contains("id"), e.getMessage());
    }

    @Test
    void ordinaryIdStaysLegal() {
        IdToken token = new IdToken("mix");
        assertEquals("mix", token.getId());
        assertEquals("Id{mix}", token.toString());
    }
}
