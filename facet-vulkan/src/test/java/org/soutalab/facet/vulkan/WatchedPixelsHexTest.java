package org.soutalab.facet.vulkan;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import org.junit.jupiter.api.Test;

/**
 * Item 9 (q-facet-v040-0711): the watched-fill pixel dump must print every texel in the same
 * AARRGGBB word order as {@code FACET_MIRROR_SOURCE}'s {@code firstOpaque}, so a leg can compare
 * the mirror's 16x16 against the game's underwater.png pixel for pixel.
 */
class WatchedPixelsHexTest {

    /** A memory word for one RGBA texel: bytes R,G,B,A read little-endian give A<<24|B<<16|G<<8|R. */
    private static int word(int r, int g, int b, int a) {
        return (a << 24) | (b << 16) | (g << 8) | r;
    }

    private static ByteBuffer rgba(int... words) {
        ByteBuffer buffer = ByteBuffer.allocateDirect(words.length * 4).order(ByteOrder.nativeOrder());
        for (int word : words) {
            buffer.putInt(word);
        }
        buffer.flip();
        return buffer;
    }

    @Test
    void dumpsEveryTexelAsArgb() {
        // (61,109,255,146) is underwater.png's first pixel in the 1.12.2 client jar: ARGB 923d6dff.
        // (185,133,92,255) is the texel leg695's firstOpaque=0xffb9855c decodes to.
        assertEquals("923d6dff,ffb9855c", VulkanTextureRegistry.watchedPixelsHex(
                rgba(word(61, 109, 255, 146), word(185, 133, 92, 255)), 2, 1));
    }

    @Test
    void missingOrOversizedFillsSaySoInsteadOfDumping() {
        assertEquals("not-carried", VulkanTextureRegistry.watchedPixelsHex(null, 16, 16));
        assertEquals("over-dump-limit(4096>1024)",
                VulkanTextureRegistry.watchedPixelsHex(rgba(new int[4096]), 64, 64));
    }
}
