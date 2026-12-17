package org.soutalab.facet.vulkan.terrain.lane1;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.lang.reflect.Field;

import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryUtil;
import org.soutalab.facet.core.geometry.PackedAxisQuad;
import org.soutalab.facet.vulkan.TestInstances;
import org.soutalab.facet.vulkan.VulkanHostBuffer;

/**
 * The general stream's texture tables hold every sprite index a face can name. An index past
 * the tables resolves to cell 0 in the shader, the atlas's first sprite, so a pack with more
 * than 8192 indexed sprites (a large pack, or the CTM tiles Facet composes itself) drew every
 * later face with that one sprite. Runs the production {@code setTextureCellTable} and
 * {@code setTextureRectTable} into host memory standing in for the mapped buffers.
 */
class Lane1TextureTableCapacityContractTest {
    private static final int SPRITES = 20_000;
    private static final int LAST = SPRITES - 1;

    @Test
    void theTablesHoldMoreThan8192Sprites() throws ReflectiveOperationException {
        long cells = MemoryUtil.nmemCalloc(1L << 16, 8L);
        long rects = MemoryUtil.nmemCalloc(1L << 16, 16L);
        try {
            Lane1TerrainFrontend frontend = TestInstances.allocate(Lane1TerrainFrontend.class);
            set(frontend, "textureCellBuffer", hostBuffer(cells));
            set(frontend, "textureRectBuffer", hostBuffer(rects));

            int[] packedCells = new int[SPRITES];
            float[] packedRects = new float[SPRITES * 4];
            for (int i = 0; i < SPRITES; i++) {
                packedCells[i] = PackedAxisQuad.packCell(i % 256, i / 256);
                packedRects[i * 4] = i;
            }
            frontend.setTextureCellTable(packedCells);
            frontend.setTextureRectTable(packedRects);

            assertEquals(LAST % 256, MemoryUtil.memGetInt(cells + LAST * 8L), "cellU of the last sprite");
            assertEquals(LAST / 256, MemoryUtil.memGetInt(cells + LAST * 8L + 4L), "cellV of the last sprite");
            assertEquals(LAST, MemoryUtil.memGetFloat(rects + LAST * 16L), "rectangle of the last sprite");
        } finally {
            MemoryUtil.nmemFree(cells);
            MemoryUtil.nmemFree(rects);
        }
    }

    /** The table logs its use at each power of two from 1024 and once at overflow, not on every growth. */
    @Test
    void usageIsLoggedAtPowersOfTwoAndOnceAtOverflow() {
        assertEquals(0, Lane1TerrainFrontend.textureTableStep(0, 900));
        assertEquals(1024, Lane1TerrainFrontend.textureTableStep(0, 1024));
        assertEquals(1024, Lane1TerrainFrontend.textureTableStep(1024, 2047), "no new line inside a step");
        assertEquals(16384, Lane1TerrainFrontend.textureTableStep(1024, 20_000));
        assertEquals(65536, Lane1TerrainFrontend.textureTableStep(16384, 65536));
        int overflow = Lane1TerrainFrontend.textureTableStep(65536, 70_000);
        assertEquals(65537, overflow);
        assertEquals(overflow, Lane1TerrainFrontend.textureTableStep(overflow, 80_000), "overflow is told once");
        assertEquals(overflow, Lane1TerrainFrontend.textureTableStep(overflow, 5000), "a later smaller table stays quiet");
    }

    private static Object hostBuffer(long address) throws ReflectiveOperationException {
        VulkanHostBuffer host = TestInstances.allocate(VulkanHostBuffer.class);
        set(host, "mapped", address);
        Object buffer = TestInstances.allocate(
                Class.forName(Lane1TerrainFrontend.class.getName() + "$GpuOrHostBuffer"));
        set(buffer, "host", host);
        return buffer;
    }

    private static void set(Object target, String name, Object value) throws ReflectiveOperationException {
        for (Class<?> type = target.getClass(); type != null; type = type.getSuperclass()) {
            try {
                Field field = type.getDeclaredField(name);
                field.setAccessible(true);
                field.set(target, value);
                return;
            } catch (NoSuchFieldException e) {
                // Declared on a superclass.
            }
        }
        throw new NoSuchFieldException(name);
    }
}
