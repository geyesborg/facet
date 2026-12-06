package org.soutalab.facet.glcompat.capture;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.lang.reflect.Field;
import java.nio.ByteBuffer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryUtil;
import org.soutalab.facet.glcompat.ffp.ShaderManager;

/**
 * DS STATE E-3 remainder (R-239): the float query router's default wrote a single
 * component, so a multi-component pname it had no case for left the rest of the
 * caller's buffer holding whatever the allocation held. The pnames pinned here are
 * the ones whose answers are derivable from the tree: the current normal and
 * texcoord read the FFP owner's tracked values; the raster family reads GL's
 * initial values, which are the only values that state can ever hold here because
 * glRasterPos is guard-refused in this converter; the evaluator grid domains read
 * GL's initials because no glMapGrid / glEvalCoord writer exists in the tree.
 * Each query must write exactly its own component count - no fewer (the defect)
 * and no more (the caller's neighbouring memory is not ours to touch).
 */
final class FloatQueryCompletenessContractTest {

    private static final int GL_CURRENT_NORMAL = 0x0B02;
    private static final int GL_CURRENT_TEXTURE_COORDS = 0x0B03;
    private static final int GL_CURRENT_RASTER_COLOR = 0x0B04;
    private static final int GL_CURRENT_RASTER_TEXTURE_COORDS = 0x0B06;
    private static final int GL_CURRENT_RASTER_POSITION = 0x0B07;
    private static final int GL_MAP1_GRID_DOMAIN = 0x0DD0;
    private static final int GL_MAP2_GRID_DOMAIN = 0x0DD2;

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
    void uninstallEntryAndRestoreAttribs() throws Exception {
        Field installed = DirectGlCaptureEntry.class.getDeclaredField("installed");
        installed.setAccessible(true);
        installed.set(null, null);
        ShaderManager.setCurrentNormal(0.0f, 0.0f, 1.0f);
        ShaderManager.setCurrentTexCoord(0.0f, 0.0f, 0.0f, 1.0f);
    }

    @Test
    void currentNormalReadsTheTrackedValueInThreeComponents() {
        ShaderManager.setCurrentNormal(0.25f, -0.5f, 0.75f);
        float[] out = queryFloats(GL_CURRENT_NORMAL, 4);
        assertEquals(0.25f, out[0]);
        assertEquals(-0.5f, out[1]);
        assertEquals(0.75f, out[2]);
        assertEquals(SENTINEL, out[3], "a three-component answer writes no fourth component");
    }

    @Test
    void currentTexCoordsReadTheTrackedValueInFourComponents() {
        ShaderManager.setCurrentTexCoord(0.125f, 0.375f, 0.625f, 0.875f);
        float[] out = queryFloats(GL_CURRENT_TEXTURE_COORDS, 4);
        assertEquals(0.125f, out[0]);
        assertEquals(0.375f, out[1]);
        assertEquals(0.625f, out[2]);
        assertEquals(0.875f, out[3]);
    }

    @Test
    void rasterFamilyAnswersGlInitialsInFull() {
        assertQuery(GL_CURRENT_RASTER_COLOR, 1.0f, 1.0f, 1.0f, 1.0f);
        assertQuery(GL_CURRENT_RASTER_TEXTURE_COORDS, 0.0f, 0.0f, 0.0f, 1.0f);
        assertQuery(GL_CURRENT_RASTER_POSITION, 0.0f, 0.0f, 0.0f, 1.0f);
    }

    @Test
    void gridDomainsAnswerGlInitialsInFull() {
        float[] map1 = queryFloats(GL_MAP1_GRID_DOMAIN, 3);
        assertEquals(0.0f, map1[0]);
        assertEquals(1.0f, map1[1]);
        assertEquals(SENTINEL, map1[2], "a two-component answer writes no third component");
        assertQuery(GL_MAP2_GRID_DOMAIN, 0.0f, 1.0f, 0.0f, 1.0f);
    }

    @Test
    void doubleFormWritesEveryComponentAtDoubleStride() {
        ByteBuffer buffer = MemoryUtil.memAlloc(8 * 8);
        try {
            long address = MemoryUtil.memAddress(buffer);
            for (int i = 0; i < 8; i++) {
                MemoryUtil.memPutDouble(address + (long) i * 8L, SENTINEL_D);
            }
            DirectGlCaptureEntry.getFloats(GL_CURRENT_RASTER_COLOR, address, true);
            assertEquals(1.0, MemoryUtil.memGetDouble(address));
            assertEquals(1.0, MemoryUtil.memGetDouble(address + 8L));
            assertEquals(1.0, MemoryUtil.memGetDouble(address + 16L));
            assertEquals(1.0, MemoryUtil.memGetDouble(address + 24L));
            assertEquals(SENTINEL_D, MemoryUtil.memGetDouble(address + 32L),
                    "a four-component answer writes no fifth component");
        } finally {
            MemoryUtil.memFree(buffer);
        }
    }

    private static void assertQuery(int pname, float... expected) {
        float[] out = queryFloats(pname, expected.length);
        for (int i = 0; i < expected.length; i++) {
            assertEquals(expected[i], out[i], "pname 0x" + Integer.toHexString(pname) + " component " + i);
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
