package org.soutalab.facet.shader.stareval.element.token;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.stareval.parser.BinaryOp;
import org.soutalab.facet.shader.stareval.parser.UnaryOp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A built operator token always carries a real operator: a null op is
 * refused by name at construction instead of rendering as
 * {@code BinaryOp{null}} / {@code UnaryOp{null}} and blowing up unnamed
 * when the parser reduces it.
 */
class OperatorTokenFrozenEntryContractTest {

    @Test
    void nullBinaryOpIsRefusedByName() {
        NullPointerException e = assertThrows(NullPointerException.class,
                () -> new BinaryOperatorToken(null));
        assertTrue(e.getMessage().contains("op"), e.getMessage());
    }

    @Test
    void nullUnaryOpIsRefusedByName() {
        NullPointerException e = assertThrows(NullPointerException.class,
                () -> new UnaryOperatorToken(null));
        assertTrue(e.getMessage().contains("op"), e.getMessage());
    }

    @Test
    void ordinaryOpsStayLegal() {
        BinaryOp binary = new BinaryOp("+", 1);
        assertEquals(binary, new BinaryOperatorToken(binary).op);
        assertEquals("BinaryOp{+{1}}", new BinaryOperatorToken(binary).toString());
        assertEquals("UnaryOp{-}", new UnaryOperatorToken(new UnaryOp("-")).toString());
    }
}
