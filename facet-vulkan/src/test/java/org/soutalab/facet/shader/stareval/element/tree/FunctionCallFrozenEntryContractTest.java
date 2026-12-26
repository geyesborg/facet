package org.soutalab.facet.shader.stareval.element.tree;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.stareval.element.ExpressionElement;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A built {@link FunctionCall} always names a real function over a real
 * argument table: a null id, a null args table, or a null argument is
 * refused by name at construction instead of slipping through (id) or
 * dying as an unnamed NPE inside the freeze (args).
 */
class FunctionCallFrozenEntryContractTest {

    private record Leaf(String name) implements ExpressionElement {
    }

    @Test
    void nullIdAndNullArgsAreRefusedByName() {
        NullPointerException id = assertThrows(NullPointerException.class,
                () -> new FunctionCall(null, List.of()));
        assertTrue(id.getMessage().contains("id"), id.getMessage());
        NullPointerException args = assertThrows(NullPointerException.class,
                () -> new FunctionCall("mix", null));
        assertTrue(args.getMessage().contains("args"), args.getMessage());
    }

    @Test
    void nullArgumentIsRefusedByIndex() {
        NullPointerException e = assertThrows(NullPointerException.class,
                () -> new FunctionCall("mix", Arrays.asList(new Leaf("a"), null)));
        assertTrue(e.getMessage().contains("args[1]"), e.getMessage());
    }

    @Test
    void ordinaryAndEmptyCallsStayLegalAndFrozen() {
        Leaf a = new Leaf("a");
        List<ExpressionElement> produced = new ArrayList<>(List.of(a));
        FunctionCall call = new FunctionCall("mix", produced);
        produced.clear();
        assertEquals("mix", call.id());
        assertEquals(List.of(a), call.args());
        assertThrows(UnsupportedOperationException.class, () -> call.args().clear());
        assertEquals(List.of(), new FunctionCall("none", List.of()).args());
    }
}
