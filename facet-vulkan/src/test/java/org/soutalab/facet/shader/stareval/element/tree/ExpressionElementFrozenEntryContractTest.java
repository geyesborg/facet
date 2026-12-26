package org.soutalab.facet.shader.stareval.element.tree;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.stareval.element.AccessibleExpressionElement;
import org.soutalab.facet.shader.stareval.parser.BinaryOp;
import org.soutalab.facet.shader.stareval.parser.UnaryOp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A built expression-tree node always carries its operator and operands:
 * a null component is refused by name at construction instead of
 * rendering as {@code UnaryExpr{null {null} }} (and friends) and blowing
 * up unnamed when the resolver walks the tree.
 */
class ExpressionElementFrozenEntryContractTest {

    private record Leaf() implements AccessibleExpressionElement {
    }

    private static void refusedByName(String name, Runnable build) {
        NullPointerException e = assertThrows(NullPointerException.class, build::run);
        assertTrue(e.getMessage().contains(name), e.getMessage());
    }

    @Test
    void nullUnaryComponentsAreRefusedByName() {
        refusedByName("op", () -> new UnaryExpressionElement(null, new Leaf()));
        refusedByName("inner", () -> new UnaryExpressionElement(new UnaryOp("-"), null));
    }

    @Test
    void nullBinaryComponentsAreRefusedByName() {
        BinaryOp plus = new BinaryOp("+", 1);
        refusedByName("op", () -> new BinaryExpressionElement(null, new Leaf(), new Leaf()));
        refusedByName("left", () -> new BinaryExpressionElement(plus, null, new Leaf()));
        refusedByName("right", () -> new BinaryExpressionElement(plus, new Leaf(), null));
    }

    @Test
    void nullAccessComponentsAreRefusedByName() {
        refusedByName("base", () -> new AccessExpressionElement(null, "x"));
        refusedByName("index", () -> new AccessExpressionElement(new Leaf(), null));
    }

    @Test
    void ordinaryNodesStayLegal() {
        Leaf leaf = new Leaf();
        assertEquals(leaf, new UnaryExpressionElement(new UnaryOp("-"), leaf).inner());
        assertEquals(leaf, new BinaryExpressionElement(new BinaryOp("+", 1), leaf, leaf).left());
        assertEquals("x", new AccessExpressionElement(leaf, "x").index());
    }
}
