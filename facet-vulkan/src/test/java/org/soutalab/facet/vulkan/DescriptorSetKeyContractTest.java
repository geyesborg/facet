package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.lwjgl.vulkan.VK10.VK_IMAGE_LAYOUT_GENERAL;
import static org.lwjgl.vulkan.VK10.VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL;

/**
 * The descriptor cache key's identity contract (0.3 harvest S5-T10, the key half).
 * <p>
 * The 0.3 failure: a descriptor-set cache keyed without the image generation let a view handle,
 * reused after its image was recreated, resurrect the previous image's descriptor set. The draw
 * side of the current defence - an evicted entry is rebuilt, never served stale - is already
 * pinned by {@code EvictedDescriptorRebuildTest}; what was unpinned is the key itself,
 * {@link VulkanGlTexture#key()}: it must cover the view, the generation and the sampling layout,
 * so any of the three changing produces a different key and therefore a cache miss, never a hit
 * on the wrong image. The item pipeline composes two texture keys the same way
 * ({@code texture.key() * 31L + lightmap.key()}), so the composition inherits the coverage.
 */
class DescriptorSetKeyContractTest {

    private static VulkanGlTexture texture(long view, long generation, boolean pairImage) throws Exception {
        VulkanGlTexture texture = VulkanGlTexture.uncreatedForTest();
        setField(texture, "view", view);
        setField(texture, "generation", generation);
        texture.notePairImage(pairImage);
        return texture;
    }

    private static void setField(VulkanGlTexture texture, String name, long value) throws Exception {
        Field field = VulkanGlTexture.class.getDeclaredField(name);
        field.setAccessible(true);
        field.setLong(texture, value);
    }

    @Test
    void theSameViewGenerationAndLayoutGiveTheSameKey() throws Exception {
        assertEquals(texture(0x1000L, 3L, false).key(), texture(0x1000L, 3L, false).key());
        assertEquals(
                ((0x1000L * 31L) ^ 3L) * 31L + VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL,
                texture(0x1000L, 3L, false).key(),
                "the key is the recorded composition: view and generation folded, layout appended");
    }

    @Test
    void aRecreatedImageOnAReusedViewGetsADifferentKey() throws Exception {
        assertNotEquals(texture(0x1000L, 3L, false).key(), texture(0x1000L, 4L, false).key(),
                "the generation bump is what keeps a reused view handle from resurrecting "
                        + "the previous image's descriptor set");
    }

    @Test
    void aDifferentViewOrLayoutGetsADifferentKey() throws Exception {
        assertNotEquals(texture(0x1000L, 3L, false).key(), texture(0x2000L, 3L, false).key());
        assertNotEquals(texture(0x1000L, 3L, false).key(), texture(0x1000L, 3L, true).key(),
                "a pair image samples in GENERAL layout: serving the read-only-layout set for it "
                        + "would be the wrong descriptor");
        assertEquals(
                ((0x1000L * 31L) ^ 3L) * 31L + VK_IMAGE_LAYOUT_GENERAL,
                texture(0x1000L, 3L, true).key());
    }
}
