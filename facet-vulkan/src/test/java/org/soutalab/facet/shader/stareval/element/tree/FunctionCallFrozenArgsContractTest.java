package org.soutalab.facet.shader.stareval.element.tree;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.stareval.element.ExpressionElement;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * A built {@link FunctionCall} keeps the arguments it was built with: the
 * parser hands over its live argument list, so the record freezes a copy
 * instead of retaining that list (or handing it back out through
 * {@code args()}) for later mutation to rewrite.
 */
class FunctionCallFrozenArgsContractTest {

    private record Leaf(String name) implements ExpressionElement {
    }

    @Test
    void producerMutationDoesNotMoveBuiltCall() {
        Leaf first = new Leaf("first");
        Leaf second = new Leaf("second");
        List<ExpressionElement> produced = new ArrayList<>(List.of(first, second));
        FunctionCall call = new FunctionCall("mix", produced);

        produced.set(0, new Leaf("swapped"));
        produced.add(new Leaf("extra"));
        produced.remove(second);

        assertEquals(List.of(first, second), call.args());
        assertSame(first, call.args().get(0));
        assertSame(second, call.args().get(1));
    }

    @Test
    void argsAccessorHandsOutFrozenList() {
        FunctionCall call = new FunctionCall("mix",
                new ArrayList<>(List.of(new Leaf("a"), new Leaf("b"))));

        @SuppressWarnings("unchecked")
        List<ExpressionElement> handedOut = (List<ExpressionElement>) call.args();
        assertThrows(UnsupportedOperationException.class, () -> handedOut.add(new Leaf("c")));
        assertThrows(UnsupportedOperationException.class, () -> handedOut.set(0, new Leaf("c")));
        assertThrows(UnsupportedOperationException.class, () -> handedOut.remove(0));
        assertThrows(UnsupportedOperationException.class, handedOut::clear);
        assertEquals(2, call.args().size());
    }

    @Test
    void orderEmptyAndEqualityArePreserved() {
        Leaf a = new Leaf("a");
        Leaf b = new Leaf("b");
        FunctionCall call = new FunctionCall("mix", List.of(b, a));
        assertEquals(List.of(b, a), call.args());
        assertEquals(new FunctionCall("mix", new ArrayList<>(List.of(b, a))), call);
        assertEquals(new FunctionCall("mix", List.of(b, a)).hashCode(), call.hashCode());
        assertEquals(List.of(), new FunctionCall("none", new ArrayList<>()).args());
        assertEquals("mix", call.id());
    }

    @Test
    void nullArgsAndNullElementsAreRefused() {
        assertThrows(NullPointerException.class, () -> new FunctionCall("mix", null));
        assertThrows(NullPointerException.class,
                () -> new FunctionCall("mix", Arrays.asList(new Leaf("a"), null)));
    }
}
