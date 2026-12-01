package org.soutalab.facet.glcompat.capture;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.lang.reflect.Field;
import java.nio.ByteBuffer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryUtil;
import org.soutalab.facet.glcompat.GLStateManager;
import org.soutalab.facet.glcompat.stacks.Color4Stack;

/**
 * DS STATE E-3 remainder (R-239): GL_CURRENT_SECONDARY_COLOR had no case in the
 * float query router, so the default answered a single zero and left the rest of
 * the caller's buffer uninitialised. The tracked state lives in the GLSM context
 * (the stack glSecondaryColor writes); the descriptor table declares this pname
 * a four-component float vector, like GL_CURRENT_COLOR. The query must answer
 * the tracked value in exactly four components - no fewer (the defect) and no
 * more (the caller's neighbouring memory is not ours to touch).
 */
final class SecondaryColorQueryContractTest {

    private static final int GL_CURRENT_SECONDARY_COLOR = 0x8459;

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
    void uninstallEntryAndRestoreSecondaryColor() throws Exception {
        Field installed = DirectGlCaptureEntry.class.getDeclaredField("installed");
        installed.setAccessible(true);
        installed.set(null, null);
        Color4Stack secondary = GLStateManager.getSecondaryColor();
        secondary.setRed(0.0f);
        secondary.setGreen(0.0f);
        secondary.setBlue(0.0f);
        secondary.setAlpha(1.0f);
    }

    @Test
    void secondaryColorReadsTheTrackedValueInFourComponents() {
        Color4Stack secondary = GLStateManager.getSecondaryColor();
        secondary.setRed(0.25f);
        secondary.setGreen(0.5f);
        secondary.setBlue(0.75f);
        // The glSecondaryColor writer never touches alpha, but the fourth component must still be the
        // state's own value rather than a constant the router invents, so pin it to a non-initial value.
        secondary.setAlpha(0.625f);
        float[] out = queryFloats(GL_CURRENT_SECONDARY_COLOR, 5);
        assertEquals(0.25f, out[0]);
        assertEquals(0.5f, out[1]);
        assertEquals(0.75f, out[2]);
        assertEquals(0.625f, out[3]);
        assertEquals(SENTINEL, out[4], "a four-component answer writes no fifth component");
    }

    @Test
    void secondaryColorAnswersTheGlInitialBeforeAnyWrite() {
        float[] out = queryFloats(GL_CURRENT_SECONDARY_COLOR, 4);
        assertEquals(0.0f, out[0]);
        assertEquals(0.0f, out[1]);
        assertEquals(0.0f, out[2]);
        assertEquals(1.0f, out[3]);
    }

    @Test
    void doubleFormWritesEveryComponentAtDoubleStride() {
        Color4Stack secondary = GLStateManager.getSecondaryColor();
        secondary.setRed(0.125f);
        secondary.setGreen(0.375f);
        secondary.setBlue(0.625f);
        secondary.setAlpha(0.875f);
        ByteBuffer buffer = MemoryUtil.memAlloc(8 * 8);
        try {
            long address = MemoryUtil.memAddress(buffer);
            for (int i = 0; i < 8; i++) {
                MemoryUtil.memPutDouble(address + (long) i * 8L, SENTINEL_D);
            }
            DirectGlCaptureEntry.getFloats(GL_CURRENT_SECONDARY_COLOR, address, true);
            assertEquals(0.125, MemoryUtil.memGetDouble(address));
            assertEquals(0.375, MemoryUtil.memGetDouble(address + 8L));
            assertEquals(0.625, MemoryUtil.memGetDouble(address + 16L));
            assertEquals(0.875, MemoryUtil.memGetDouble(address + 24L));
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
