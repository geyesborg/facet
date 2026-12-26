package org.soutalab.facet.forge.terrain;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The rule-table accessors return the frozen tables built once at class load:
 * same contents and declaration order as building them per call, immutable,
 * and the same instance on every call so no per-call list or stream is built.
 */
class SpecialFaceCullRulesCachedTablesContractTest {

    @Test
    void subjectsMatchDeclarationOrderOracle() {
        assertEquals(List.of(SpecialFaceCullRules.Subject.values()),
                SpecialFaceCullRules.subjects());
    }

    @Test
    void executedMatchesStreamFilterOracle() {
        List<SpecialFaceCullRules.Subject> oracle = List.of(SpecialFaceCullRules.Subject.values())
                .stream()
                .filter(s -> s.coverage() == SpecialFaceCullRules.Coverage.SELF_RULE)
                .toList();
        assertEquals(oracle, SpecialFaceCullRules.executed());
        assertEquals(List.of(SpecialFaceCullRules.Subject.ITEM_FRAME,
                        SpecialFaceCullRules.Subject.DUPLICATE_MODEL_QUAD),
                SpecialFaceCullRules.executed());
    }

    @Test
    void tablesAreTheSameFrozenInstanceOnEveryCall() {
        assertSame(SpecialFaceCullRules.subjects(), SpecialFaceCullRules.subjects());
        assertSame(SpecialFaceCullRules.executed(), SpecialFaceCullRules.executed());
        assertThrows(UnsupportedOperationException.class,
                () -> SpecialFaceCullRules.subjects().add(SpecialFaceCullRules.Subject.LEAVES));
        assertThrows(UnsupportedOperationException.class,
                () -> SpecialFaceCullRules.executed().remove(0));
    }
}
