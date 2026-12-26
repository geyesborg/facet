package org.soutalab.facet.core.cem;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * A {@link CemModelEntry} binds a custom part tree to a vanilla part by name
 * and by the slot that name was allocated in the flat part table. The parser
 * refuses a missing/empty {@code part} and allocates the slot itself, but the
 * record used to freeze any pair, including an empty name and a negative slot
 * that names no part at all.
 */
class CemModelEntryBindingContractTest {

    private static CemPart customPart() {
        return new CemPart(1, 0, "custom",
                0f, 0f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f,
                64, 32, false, false, "", null,
                List.of(), List.of(), List.of());
    }

    @Test
    void emptyVanillaPartIsRefused() {
        IllegalArgumentException empty = assertThrows(IllegalArgumentException.class,
                () -> new CemModelEntry("", 0, false, customPart(), List.of()));
        assertTrue(empty.getMessage().contains("vanillaPart"), empty.getMessage());
    }

    @Test
    void negativeVanillaPartIndexIsRefused() {
        IllegalArgumentException negative = assertThrows(IllegalArgumentException.class,
                () -> new CemModelEntry("head", -1, false, customPart(), List.of()));
        assertTrue(negative.getMessage().contains("vanillaPartIndex"), negative.getMessage());
    }

    @Test
    void ordinaryBindingIsAccepted() {
        CemPart custom = customPart();
        CemModelEntry entry = new CemModelEntry("head", 0, true, custom, List.of());
        assertEquals("head", entry.vanillaPart());
        assertEquals(0, entry.vanillaPartIndex());
        assertTrue(entry.attach());
        assertEquals(custom, entry.customPart());
        assertEquals(List.of(), entry.animations());
    }
}
