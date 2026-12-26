package org.soutalab.facet.shader.stareval.element.tree.partial;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.stareval.element.AccessibleExpressionElement;
import org.soutalab.facet.shader.stareval.element.tree.BinaryExpressionElement;
import org.soutalab.facet.shader.stareval.parser.BinaryOp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A partial binary expression on the parser stack always carries its
 * left operand and operator: a null component is refused by name at
 * construction instead of rendering as
 * {@code PartialBinaryExpression{ {null} null}} and blowing up unnamed
 * in {@code getPriority()} or when {@code resolveWith} wraps it. The
 * right operand completing it is refused by name the same way.
 */
class PartialBinaryFrozenEntryContractTest {

    private record Leaf() implements AccessibleExpressionElement {
    }

    private static void refusedByName(String name, Runnable build) {
        NullPointerException e = assertThrows(NullPointerException.class, build::run);
        assertTrue(e.getMessage().contains(name), e.getMessage());
    }

    @Test
    void nullComponentsAreRefusedByName() {
        BinaryOp plus = new BinaryOp("+", 1);
        refusedByName("left", () -> new PartialBinaryExpression(null, plus));
        refusedByName("op", () -> new PartialBinaryExpression(new Leaf(), null));
    }

    @Test
    void nullRightOperandIsRefusedByName() {
        PartialBinaryExpression partial =
                new PartialBinaryExpression(new Leaf(), new BinaryOp("+", 1));
        refusedByName("right", () -> partial.resolveWith(null));
    }

    @Test
    void ordinaryPartialStillResolves() {
        Leaf left = new Leaf();
        Leaf right = new Leaf();
        BinaryOp plus = new BinaryOp("+", 1);
        PartialBinaryExpression partial = new PartialBinaryExpression(left, plus);
        assertEquals(1, partial.getPriority());
        BinaryExpressionElement resolved = partial.resolveWith(right);
        assertEquals(plus, resolved.op());
        assertEquals(left, resolved.left());
        assertEquals(right, resolved.right());
    }
}
