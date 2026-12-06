package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

final class VulkanOpaqueCopyBindingTableTest {
    @Test
    void cachesSwapchainImageRotationWithoutReallocation() {
        VulkanOpaqueCopy.BindingTable table = new VulkanOpaqueCopy.BindingTable();
        assertEquals(0L, table.find(101L, 201L, 1L));
        table.add(101L, 201L, 1L, 1001L);
        table.add(102L, 202L, 1L, 1002L);
        table.add(103L, 203L, 1L, 1003L);

        assertEquals(1001L, table.find(101L, 201L, 1L));
        assertEquals(1002L, table.find(102L, 202L, 1L));
        assertEquals(1003L, table.find(103L, 203L, 1L));
        // Generation bump must miss so stale views are never reused
        assertEquals(0L, table.find(101L, 201L, 2L));
        assertTrue(table.hasRoom());
    }

    @Test
    void boundsCapacityAtMaxSourceBindings() {
        VulkanOpaqueCopy.BindingTable table = new VulkanOpaqueCopy.BindingTable();
        for (int i = 0; i < VulkanOpaqueCopy.MAX_SOURCE_BINDINGS; i++) {
            assertTrue(table.hasRoom());
            table.add(10L + i, 20L + i, 1L, 30L + i);
        }
        assertFalse(table.hasRoom());
        assertEquals(30L, table.find(10L, 20L, 1L));
    }
}
