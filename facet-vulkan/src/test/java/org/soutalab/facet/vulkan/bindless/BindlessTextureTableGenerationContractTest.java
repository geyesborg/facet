package org.soutalab.facet.vulkan.bindless;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A handle packs {@code generation << 12 | slot}, so the generation has 19 positive bits:
 * reusing one slot past that point used to hand out a negative handle that is not
 * {@link BindlessTextureTable#INVALID_HANDLE}. A caller checking only for that value took it
 * as live and resolved it through {@code slotOf} to -1. The exhausted slot must retire and
 * registration must fall through to a slot whose handle still resolves.
 */
class BindlessTextureTableGenerationContractTest {

    /** Registrations that take one slot's generation to the largest positive handle. */
    private static final int MAX_GENERATION = Integer.MAX_VALUE >>> 12;

    private static void exhaustFirstSlot(BindlessTextureTable table) {
        for (int i = 0; i < MAX_GENERATION; i++) {
            int handle = table.register(100);
            assertTrue(handle > 0, "registration " + i + " handle " + handle);
            assertEquals(0, table.slotOf(handle));
            table.release(100);
        }
        assertEquals(0, table.size());
    }

    @Test
    void exhaustedSlotRetiresAndRegistrationFallsThroughToAFreshSlot() {
        BindlessTextureTable table = new BindlessTextureTable(2);
        exhaustFirstSlot(table);

        int handle = table.register(200);
        assertTrue(handle > 0, "handle " + handle);
        assertEquals(1, table.slotOf(handle));
        assertEquals(handle, table.handleOf(200));
        assertEquals(1, table.size());
        assertEquals(-1, table.glIdAt(0));
    }

    @Test
    void tableWithOnlyAnExhaustedSlotRefusesInsteadOfHandingOutANegativeHandle() {
        BindlessTextureTable table = new BindlessTextureTable(1);
        exhaustFirstSlot(table);

        assertEquals(BindlessTextureTable.INVALID_HANDLE, table.register(200));
        assertEquals(BindlessTextureTable.INVALID_HANDLE, table.handleOf(200));
        assertEquals(0, table.size());
    }
}
