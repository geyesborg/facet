package org.soutalab.facet.core.cem;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

/**
 * The axis-letter fields in the model parser already accept any case,
 * so an animation target spelled {@code this.TX} (or an expression
 * reference to {@code head.Rx}) means that variable, not an
 * unresolvable target that rejects the whole model.
 */
class CemVariableTypeUppercaseContractTest {

    @Test
    void uppercaseAndMixedCaseSpellingsApply() {
        assertEquals(CemVariableType.TX, CemVariableType.parse("TX"));
        assertEquals(CemVariableType.RX, CemVariableType.parse("Rx"));
        assertEquals(CemVariableType.SZ, CemVariableType.parse("sZ"));
        assertEquals(CemVariableType.OY, CemVariableType.parse("OY"));
    }

    @Test
    void lowercaseSpellingsAreUnchanged() {
        assertEquals(CemVariableType.TX, CemVariableType.parse("tx"));
        assertEquals(CemVariableType.RY, CemVariableType.parse("ry"));
        assertEquals(CemVariableType.SZ, CemVariableType.parse("sz"));
    }

    @Test
    void unknownNamesStillResolveToNull() {
        assertNull(CemVariableType.parse("zz"));
        assertNull(CemVariableType.parse("visible"), "visible stays absent in the G5 profile");
        assertNull(CemVariableType.parse(""));
        assertNull(CemVariableType.parse(null));
    }
}
