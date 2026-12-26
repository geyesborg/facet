package org.soutalab.facet.core.cem;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * {@link CemPart#index} is the part's slot in the program's flat part table and
 * {@link CemPart#parentIndex} names the slot allocated before it (the vanilla part
 * for a top-level custom part, the parent part for a submodel), or -1 for no parent.
 * The record used to freeze any pair, including a negative index, a parent below -1,
 * a part parented to itself, and a parent slot that only exists after the part.
 */
class CemPartIdentityContractTest {

    private static CemPart part(int index, int parentIndex) {
        return new CemPart(index, parentIndex, "part" + index,
                0f, 0f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f,
                64, 32, false, false, "", null,
                List.of(), List.of(), List.of());
    }

    @Test
    void impossibleIdentitiesAreRefused() {
        IllegalArgumentException negative =
                assertThrows(IllegalArgumentException.class, () -> part(-1, -1));
        assertTrue(negative.getMessage().contains("index"), negative.getMessage());
        assertThrows(IllegalArgumentException.class, () -> part(0, -2));
        assertThrows(IllegalArgumentException.class, () -> part(2, 2));
        IllegalArgumentException later =
                assertThrows(IllegalArgumentException.class, () -> part(2, 3));
        assertTrue(later.getMessage().contains("parentIndex"), later.getMessage());
    }

    @Test
    void rootAndEarlierParentIdentitiesAreAccepted() {
        CemPart root = part(0, -1);
        assertEquals(0, root.index());
        assertEquals(-1, root.parentIndex());
        CemPart child = part(2, 1);
        assertEquals(2, child.index());
        assertEquals(1, child.parentIndex());
        assertEquals("part2", child.id());
    }

    @Test
    void ordinaryPartWithSubmodelIsAccepted() {
        CemPart submodel = part(3, 2);
        CemPart parent = new CemPart(2, 0, "parent",
                1f, 2f, 3f, 0f, 0f, 0f, 1f, 0f, 0f, 0f,
                64, 32, false, false, "", "sheet.png",
                List.of(), List.of(), List.of(submodel));
        assertEquals(List.of(submodel), parent.submodels());
        assertEquals(2, parent.submodels().get(0).parentIndex());
    }
}
