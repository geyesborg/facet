package org.soutalab.facet.core.cem;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * A {@link CemProgram.ChildRef} is one child of a composed vanilla part:
 * either a known vanilla child named by {@code vanillaChildName}, or a custom
 * entry. {@code compose()} only ever files one side, but the record used to
 * freeze both or neither, so {@code isVanilla()} and {@code isCustom()} could
 * both be true or both be false for the same child.
 */
class CemChildRefContractTest {

    private static CemModelEntry customEntry() {
        CemPart custom = new CemPart(1, 0, "custom",
                0f, 0f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f,
                64, 32, false, false, "", null,
                List.of(), List.of(), List.of());
        return new CemModelEntry("head", 0, true, custom, List.of());
    }

    @Test
    void neitherSideIsRefused() {
        IllegalArgumentException neither = assertThrows(IllegalArgumentException.class,
                () -> new CemProgram.ChildRef(null, null));
        assertTrue(neither.getMessage().contains("exactly one"), neither.getMessage());
    }

    @Test
    void bothSidesAreRefused() {
        IllegalArgumentException both = assertThrows(IllegalArgumentException.class,
                () -> new CemProgram.ChildRef("vanilla_hat", customEntry()));
        assertTrue(both.getMessage().contains("exactly one"), both.getMessage());
    }

    @Test
    void vanillaAndCustomRefsKeepTheirSide() {
        CemProgram.ChildRef vanilla = new CemProgram.ChildRef("vanilla_hat", null);
        assertTrue(vanilla.isVanilla());
        assertFalse(vanilla.isCustom());
        assertEquals("vanilla_hat", vanilla.vanillaChildName());
        assertNull(vanilla.customEntry());

        CemModelEntry entry = customEntry();
        CemProgram.ChildRef custom = new CemProgram.ChildRef(null, entry);
        assertFalse(custom.isVanilla());
        assertTrue(custom.isCustom());
        assertNull(custom.vanillaChildName());
        assertEquals(entry, custom.customEntry());
    }
}
