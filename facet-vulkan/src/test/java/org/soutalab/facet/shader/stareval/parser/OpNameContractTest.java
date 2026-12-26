package org.soutalab.facet.shader.stareval.parser;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

/**
 * {@code UnaryOp} / {@code BinaryOp} accepted a null or blank name, so
 * {@code UnaryOp.toString()} could return null and two distinct
 * operators with no name compared equal. The name is the operator's
 * identity (every producer in {@code IrisOptions} passes a fixed
 * identifier such as {@code "multiply"}), so construction now refuses
 * a null or blank name. Priority is only an ordering, so any value
 * stays accepted.
 */
class OpNameContractTest {

    @Test
    void nullOrBlankNameRefuses() {
        assertThrows(IllegalArgumentException.class, () -> new UnaryOp(null));
        assertThrows(IllegalArgumentException.class, () -> new UnaryOp(""));
        assertThrows(IllegalArgumentException.class, () -> new UnaryOp("  "));
        assertThrows(IllegalArgumentException.class, () -> new BinaryOp(null, 0));
        assertThrows(IllegalArgumentException.class, () -> new BinaryOp("", 0));
        assertThrows(IllegalArgumentException.class, () -> new BinaryOp("  ", 0));
    }

    @Test
    void namedOperatorsAreUnchanged() {
        assertEquals("negate", new UnaryOp("negate").toString());
        assertEquals("multiply{0}", new BinaryOp("multiply", 0).toString());
        assertEquals(new BinaryOp("or", 10), new BinaryOp("or", 10));
        assertEquals(-1, new BinaryOp("tighter", -1).priority());
    }
}
