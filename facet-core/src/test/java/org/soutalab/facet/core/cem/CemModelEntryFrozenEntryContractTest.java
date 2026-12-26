package org.soutalab.facet.core.cem;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * A {@link CemModelEntry} freezes its ordered animation update plan into an
 * immutable table. The parser hands over an empty list for a part with no
 * animations and real entries otherwise, never null, but a directly built
 * entry with a null table or a null element used to die as an unnamed NPE
 * inside {@code List.copyOf}.
 */
class CemModelEntryFrozenEntryContractTest {

    private static CemPart customPart() {
        return new CemPart(1, 0, "custom",
                0f, 0f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f,
                64, 32, false, false, "", null,
                List.of(), List.of(), List.of());
    }

    private static CemAnimation animation() {
        return new CemAnimation(0, CemVariableType.RX, new CemExpr.FloatConst(0.5f));
    }

    @Test
    void nullAnimationsTableIsRefusedByName() {
        NullPointerException nullTable = assertThrows(NullPointerException.class,
                () -> new CemModelEntry("head", 0, false, customPart(), null));
        assertTrue(nullTable.getMessage().contains("animations"), nullTable.getMessage());
    }

    @Test
    void nullAnimationElementIsRefusedByName() {
        NullPointerException nullElement = assertThrows(NullPointerException.class,
                () -> new CemModelEntry("head", 0, false, customPart(),
                        Arrays.asList(animation(), null)));
        assertTrue(nullElement.getMessage().contains("animations[1]"), nullElement.getMessage());
    }

    @Test
    void emptyAndOrdinaryAnimationsStayLegalAndFrozen() {
        assertEquals(List.of(),
                new CemModelEntry("head", 0, false, customPart(), List.of()).animations());
        CemAnimation animation = animation();
        List<CemAnimation> mutable = new ArrayList<>(List.of(animation));
        CemModelEntry entry = new CemModelEntry("head", 0, true, customPart(), mutable);
        mutable.clear();
        assertEquals(List.of(animation), entry.animations());
        assertThrows(UnsupportedOperationException.class,
                () -> entry.animations().add(animation));
    }
}
