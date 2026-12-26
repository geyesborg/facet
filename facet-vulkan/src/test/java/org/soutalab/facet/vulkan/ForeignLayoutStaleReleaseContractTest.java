package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.lwjgl.vulkan.VK10.VK_IMAGE_LAYOUT_GENERAL;
import static org.lwjgl.vulkan.VK10.VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL;
import static org.lwjgl.vulkan.VK10.VK_IMAGE_LAYOUT_UNDEFINED;

/**
 * A stale release must not evict the fact of a new image that reused the handle.
 * <p>
 * The ledger removes a shared layout fact when its last wrapper is released, precisely so a later image
 * reusing the handle starts from its own declaration. If the retired state is released once more after
 * that new declaration, removing by handle alone would drop the new image's fact while its wrapper is
 * still live, and the next barrier would declare {@code UNDEFINED} instead of the layout the owner
 * declared. The release therefore only counts while the table still holds that exact state.
 */
class ForeignLayoutStaleReleaseContractTest {

    private static final long IMAGE = 0x2159_0001L;

    @Test
    void aStaleReleaseDoesNotEvictTheFactOfAReusedHandle() {
        VulkanGlTexture.ForeignLayoutState retired =
                VulkanGlTexture.declareForeignImage(IMAGE, VK_IMAGE_LAYOUT_GENERAL);
        VulkanForeignLayoutLedger.releaseForeignImage(retired);
        assertEquals(VK_IMAGE_LAYOUT_UNDEFINED, VulkanGlTexture.foreignLayoutOf(IMAGE),
                "the fact is dropped with its last wrapper");

        VulkanGlTexture.ForeignLayoutState reused =
                VulkanGlTexture.declareForeignImage(IMAGE, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);
        assertNotSame(retired, reused, "a reused handle gets its own fact");
        try {
            VulkanForeignLayoutLedger.releaseForeignImage(retired);
            assertEquals(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL, VulkanGlTexture.foreignLayoutOf(IMAGE),
                    "a stale release must not evict the new image's fact");
        } finally {
            VulkanForeignLayoutLedger.releaseForeignImage(reused);
        }
        assertEquals(VK_IMAGE_LAYOUT_UNDEFINED, VulkanGlTexture.foreignLayoutOf(IMAGE),
                "the live fact is still dropped with its last wrapper");
    }

    @Test
    void releasingNothingChangesNothing() {
        VulkanForeignLayoutLedger.releaseForeignImage(null);
        assertEquals(VK_IMAGE_LAYOUT_UNDEFINED, VulkanGlTexture.foreignLayoutOf(IMAGE));
    }
}
