package org.soutalab.facet.vulkan;

import static org.junit.jupiter.api.Assertions.assertNull;

import java.awt.image.BufferedImage;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import org.junit.jupiter.api.Test;

/**
 * Issue #1626: {@code VulkanTextureRegistry.rgbaOf} sizes its native allocation and its write
 * loops with int expressions in the image dimensions. An image past 2^29 texels would wrap the
 * allocation while the loops kept the unwrapped count, writing past the buffer into the
 * allocator's heap. The conversion must refuse such an image (return null) before it touches
 * the raster or any native memory. The image here only reports huge dimensions; it allocates
 * a 1x1 raster, so the test itself stays small.
 */
final class RgbaOfSizeLimitTest {

    @Test
    void oversizedImageIsRefusedBeforeConversion() throws Exception {
        BufferedImage huge = new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB) {
            @Override
            public int getWidth() {
                return 65536;
            }

            @Override
            public int getHeight() {
                return 65536;
            }
        };
        Method rgbaOf = VulkanTextureRegistry.class.getDeclaredMethod("rgbaOf", BufferedImage.class);
        rgbaOf.setAccessible(true);
        Object registry = TestInstances.allocate(VulkanTextureRegistry.class);
        ByteBuffer out = (ByteBuffer) rgbaOf.invoke(registry, huge);
        assertNull(out);
    }
}
