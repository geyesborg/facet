package org.soutalab.facet.vulkan;

import org.soutalab.facet.glcompat.capture.DirectGlCaptureEntry;
import org.soutalab.facet.glcompat.capture.GlFn;

import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryUtil;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Perf seat 63 under #1822: the settled-capture test in
 * {@code TextureCaptureStore.releaseSettledTextureCaptures()} (and the same test in the
 * over-budget eviction pass) answered "supplied at the capture's current serial" with two
 * probes of {@code suppliedSerials} - {@code containsKey}, then {@code get}. One probe is
 * exact: a live capture's serial always comes from {@code texUploadSerial.incrementAndGet()}
 * over a counter that starts (and resets in {@code clear()}, together with the captures and
 * the supplied map) at 0, so a live serial is at least 1, while the map's absent value is
 * its default 0. Absent therefore already reads as "not supplied at this serial".
 *
 * <p>This pins the three answers the single probe must keep distinct through the production
 * release path: never supplied (absent) keeps its copy, supplied then rewritten (recorded
 * serial now stale) keeps its copy, and supplied at the current serial is released.
 */
class TextureCaptureSuppliedSerialSingleProbeContractTest {
    private static final int GL_TEXTURE_2D = 0x0DE1;
    private static final int GL_RGBA = 0x1908;
    private static final int GL_UNSIGNED_BYTE = 0x1401;

    @Test
    void releaseDistinguishesAbsentStaleAndCurrentSuppliedSerials() throws Exception {
        var ctor = DirectGlCaptureEntry.class.getDeclaredConstructor();
        ctor.setAccessible(true);
        DirectGlCaptureEntry stub = ctor.newInstance();
        Method dispatch = DirectGlCaptureEntry.class.getDeclaredMethod("dispatchArgs", GlFn.class, long[].class);
        dispatch.setAccessible(true);
        Map<String, Integer> ids = DirectGlCaptureEntry.ids();
        Field installedField = DirectGlCaptureEntry.class.getDeclaredField("installed");
        installedField.setAccessible(true);
        Object previous = installedField.get(null);
        installedField.set(null, stub);

        ByteBuffer first = MemoryUtil.memAlloc(4 * 4 * 4);
        ByteBuffer rewritten = MemoryUtil.memAlloc(4 * 4 * 4);
        for (int i = 0; i < 16; i++) {
            first.putInt(i * 4, 0x10203040 + i);
            rewritten.putInt(i * 4, 0x50607080 + i);
        }
        try {
            TextureCaptureStore store = VulkanTextureRegistry.captureStore();

            // Texture 30: supplied, then rewritten with different pixels - the recorded
            // supplied serial is stale against the capture's bumped serial.
            uploadFull(dispatch, stub, ids, 30, first);
            assertNotNull(store.textureUploadRgba8(30, 0, null), "supply records the serial");
            uploadFull(dispatch, stub, ids, 30, rewritten);

            // Texture 31: uploaded, never supplied - no suppliedSerials entry at all.
            uploadFull(dispatch, stub, ids, 31, first);

            // Texture 32: supplied at its current serial - the one settled copy.
            uploadFull(dispatch, stub, ids, 32, first);
            assertNotNull(store.textureUploadRgba8(32, 0, null), "supply records the serial");

            long[] released = store.releaseSettledTextureCaptures();
            assertEquals(1L, released[0], "exactly the current-serial settled level is released");
            assertEquals(64L, released[1], "a 4x4 RGBA8 level is 64 bytes");

            assertNotNull(store.textureUploadRgba8(30, 0, null),
                    "supplied-then-rewritten keeps its copy (stale recorded serial)");
            assertNotNull(store.textureUploadRgba8(31, 0, null),
                    "never supplied keeps its copy (absent entry)");
            assertNull(store.textureUploadRgba8(32, 0, null), "the settled copy is gone");
        } finally {
            installedField.set(null, previous);
            MemoryUtil.memFree(first);
            MemoryUtil.memFree(rewritten);
        }
    }

    private static void uploadFull(Method dispatch, DirectGlCaptureEntry stub, Map<String, Integer> ids, int name,
            ByteBuffer pixels) throws Exception {
        invoke(dispatch, stub, ids, "glBindTexture", GL_TEXTURE_2D, name);
        invoke(dispatch, stub, ids, "glTexImage2D", GL_TEXTURE_2D, 0, GL_RGBA, 4, 4, 0, GL_RGBA,
                GL_UNSIGNED_BYTE, MemoryUtil.memAddress(pixels));
    }

    private static void invoke(Method dispatch, DirectGlCaptureEntry stub, Map<String, Integer> ids, String name,
            long... args) throws Exception {
        long[] c = new long[16];
        System.arraycopy(args, 0, c, 0, args.length);
        dispatch.invoke(stub, DirectGlCaptureEntry.row(ids.get(name)), c);
    }
}
