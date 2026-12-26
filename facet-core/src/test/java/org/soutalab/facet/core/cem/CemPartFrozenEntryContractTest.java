package org.soutalab.facet.core.cem;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * A {@link CemPart} freezes its boxes, sprites and submodels into immutable
 * tables. The parser always hands over real lists, but a directly built part
 * with a null list or element died as an unnamed NPE inside
 * {@code List.copyOf}, naming neither the part nor which table was missing.
 */
class CemPartFrozenEntryContractTest {

    private static CemPart part(List<CemBox> boxes, List<CemSprite> sprites,
            List<CemPart> submodels) {
        return new CemPart(1, 0, "custom",
                0f, 0f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f,
                64, 32, false, false, "", null,
                boxes, sprites, submodels);
    }

    @Test
    void nullTablesAreRefusedByName() {
        NullPointerException boxes = assertThrows(NullPointerException.class,
                () -> part(null, List.of(), List.of()));
        assertTrue(boxes.getMessage().contains("boxes"), boxes.getMessage());
        NullPointerException sprites = assertThrows(NullPointerException.class,
                () -> part(List.of(), null, List.of()));
        assertTrue(sprites.getMessage().contains("sprites"), sprites.getMessage());
        NullPointerException submodels = assertThrows(NullPointerException.class,
                () -> part(List.of(), List.of(), null));
        assertTrue(submodels.getMessage().contains("submodels"), submodels.getMessage());
    }

    @Test
    void nullElementsAreRefusedByName() {
        NullPointerException box = assertThrows(NullPointerException.class,
                () -> part(Arrays.asList((CemBox) null), List.of(), List.of()));
        assertTrue(box.getMessage().contains("boxes[0]"), box.getMessage());
        NullPointerException submodel = assertThrows(NullPointerException.class,
                () -> part(List.of(), List.of(), Arrays.asList((CemPart) null)));
        assertTrue(submodel.getMessage().contains("submodels[0]"), submodel.getMessage());
    }

    @Test
    void emptyTablesStayLegal() {
        CemPart part = part(List.of(), List.of(), List.of());
        assertEquals(List.of(), part.boxes());
        assertEquals(List.of(), part.sprites());
        assertEquals(List.of(), part.submodels());
    }
}
