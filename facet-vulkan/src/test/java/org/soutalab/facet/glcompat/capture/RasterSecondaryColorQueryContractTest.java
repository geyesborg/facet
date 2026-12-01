package org.soutalab.facet.glcompat.capture;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.lang.reflect.Field;
import java.nio.ByteBuffer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryUtil;

/**
 * DS STATE E-3 remainder (R-239): GL_CURRENT_RASTER_SECONDARY_COLOR had no case in
 * the float query router, so the default answered a single zero and left the rest of
 * the caller's buffer uninitialised. The only writer of the raster secondary colour,
 * glRasterPos, is refused, so the value can never move off the GL initial value -
 * (0, 0, 0, 1), the four-component RGBA float the OpenGL Compatibility Profile spec
 * (Table 23.13, Current Values and Associated Data) defines for this pname. The query
 * must answer that value in exactly four components - no fewer (the defect) and no
 * more (the caller's neighbouring memory is not ours to touch).
 */
final class RasterSecondaryColorQueryContractTest {

    private static final int GL_CURRENT_RASTER_SECONDARY_COLOR = 0x845F;

    private static final float SENTINEL = -777.25f;
    private static final double SENTINEL_D = -777.25;

    /** The static query route reads the installed entry; install a bare one (the package's own idiom). */
    @BeforeEach
    void installEntry() throws Exception {
        var ctor = DirectGlCaptureEntry.class.getDeclaredConstructor();
        ctor.setAccessible(true);
        Field installed = DirectGlCaptureEntry.class.getDeclaredField("installed");
        installed.setAccessible(true);
        installed.set(null, ctor.newInstance());
    }

    @AfterEach
    void uninstallEntry() throws Exception {
        Field installed = DirectGlCaptureEntry.class.getDeclaredField("installed");
        installed.setAccessible(true);
        installed.set(null, null);
    }

    @Test
    void rasterSecondaryColorAnswersTheSpecInitialInFourComponents() {
        float[] out = queryFloats(GL_CURRENT_RASTER_SECONDARY_COLOR, 5);
        assertEquals(0.0f, out[0]);
        assertEquals(0.0f, out[1]);
        assertEquals(0.0f, out[2]);
        assertEquals(1.0f, out[3]);
        assertEquals(SENTINEL, out[4], "a four-component answer writes no fifth component");
    }

    @Test
    void doubleFormWritesEveryComponentAtDoubleStride() {
        ByteBuffer buffer = MemoryUtil.memAlloc(8 * 8);
        try {
            long address = MemoryUtil.memAddress(buffer);
            for (int i = 0; i < 8; i++) {
                MemoryUtil.memPutDouble(address + (long) i * 8L, SENTINEL_D);
            }
            DirectGlCaptureEntry.getFloats(GL_CURRENT_RASTER_SECONDARY_COLOR, address, true);
            assertEquals(0.0, MemoryUtil.memGetDouble(address));
            assertEquals(0.0, MemoryUtil.memGetDouble(address + 8L));
            assertEquals(0.0, MemoryUtil.memGetDouble(address + 16L));
            assertEquals(1.0, MemoryUtil.memGetDouble(address + 24L));
            assertEquals(SENTINEL_D, MemoryUtil.memGetDouble(address + 32L),
                    "a four-component answer writes no fifth component");
        } finally {
            MemoryUtil.memFree(buffer);
        }
    }

    /** Runs one float query over a sentinel-filled buffer and reads the components back. */
    private static float[] queryFloats(int pname, int components) {
        ByteBuffer buffer = MemoryUtil.memAlloc(components * 4);
        try {
            long address = MemoryUtil.memAddress(buffer);
            for (int i = 0; i < components; i++) {
                MemoryUtil.memPutFloat(address + (long) i * 4L, SENTINEL);
            }
            DirectGlCaptureEntry.getFloats(pname, address, false);
            float[] out = new float[components];
            for (int i = 0; i < components; i++) {
                out[i] = MemoryUtil.memGetFloat(address + (long) i * 4L);
            }
            return out;
        } finally {
            MemoryUtil.memFree(buffer);
        }
    }
}
