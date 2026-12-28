package org.soutalab.facet.glcompat.capture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.system.MemoryUtil;
import org.soutalab.facet.glcompat.GLSMQueries;
import org.soutalab.facet.glcompat.GLSMTextures;
import org.soutalab.facet.glcompat.GLStateManager;
import org.soutalab.facet.glcompat.backend.DirectGlExecutor;
import org.soutalab.facet.glcompat.states.PixelStoreState;
import org.soutalab.facet.vulkan.GlsmBufferState;
import org.soutalab.facet.vulkan.PixelUnpackState;

/**
 * Contract for the sixteen GL pixel-store parameters across the GLSM, raw capture and
 * direct-GL entrances: valid values round-trip through every integer/float/boolean query,
 * defaults are GL's initials (alignment 4, everything else 0), and illegal values
 * (alignment not 1/2/4/8, negative lengths/skips) are refused with GL_INVALID_VALUE
 * while the previously stored value keeps answering. Boolean pnames accept any integer
 * and normalize nonzero to 1.
 */
final class PixelStoreQueryValidationContractTest {

    private static final int GL_INVALID_VALUE = 0x0501;
    private static final int[] PNAMES = {
            GL11.GL_UNPACK_SWAP_BYTES, GL11.GL_UNPACK_LSB_FIRST,
            GL11.GL_UNPACK_ROW_LENGTH, GL11.GL_UNPACK_SKIP_ROWS,
            GL11.GL_UNPACK_SKIP_PIXELS, GL11.GL_UNPACK_ALIGNMENT,
            GL12.GL_UNPACK_SKIP_IMAGES, GL12.GL_UNPACK_IMAGE_HEIGHT,
            GL11.GL_PACK_SWAP_BYTES, GL11.GL_PACK_LSB_FIRST,
            GL11.GL_PACK_ROW_LENGTH, GL11.GL_PACK_SKIP_ROWS,
            GL11.GL_PACK_SKIP_PIXELS, GL11.GL_PACK_ALIGNMENT,
            GL12.GL_PACK_SKIP_IMAGES, GL12.GL_PACK_IMAGE_HEIGHT
    };

    private DirectGlCaptureEntry previousEntry;
    private DirectGlCaptureEntry stub;
    private Field installedField;
    private Thread savedHolder;
    private boolean savedBypass;
    private PixelStoreState savedUnpack;
    private PixelStoreState savedPack;
    private int[] savedBufferValues;
    private int[] savedTrackerValues;

    @BeforeEach
    void saveAndInstall() throws Exception {
        savedHolder = GLStateManager.getDrawableGLHolder();
        savedBypass = GLStateManager.BYPASS_CACHE;
        GLStateManager.setDrawableGLHolder(Thread.currentThread());
        GLStateManager.BYPASS_CACHE = false;
        savedUnpack = GLStateManager.ctx().pixelUnpackState;
        savedPack = GLStateManager.ctx().pixelPackState;
        GlsmBufferState buffers = GlsmBufferState.current();
        savedBufferValues = new int[PNAMES.length];
        savedTrackerValues = new int[PNAMES.length];
        for (int i = 0; i < PNAMES.length; i++) {
            savedBufferValues[i] = buffers.pixelStore(PNAMES[i]);
            savedTrackerValues[i] = DirectGlExecutor.EXECUTOR.getInteger(PNAMES[i]);
        }
        DirectGlExecutor.EXECUTOR.getError();

        var ctor = DirectGlCaptureEntry.class.getDeclaredConstructor();
        ctor.setAccessible(true);
        installedField = DirectGlCaptureEntry.class.getDeclaredField("installed");
        installedField.setAccessible(true);
        previousEntry = (DirectGlCaptureEntry) installedField.get(null);
        stub = ctor.newInstance();
        installedField.set(null, stub);
    }

    @AfterEach
    void restore() throws Exception {
        try {
            GLStateManager.ctx().pixelUnpackState = savedUnpack;
            GLStateManager.ctx().pixelPackState = savedPack;
            GlsmBufferState buffers = GlsmBufferState.current();
            for (int i = 0; i < PNAMES.length; i++) {
                buffers.pixelStore(PNAMES[i], savedBufferValues[i]);
                DirectGlExecutor.EXECUTOR.pixelStorei(PNAMES[i], savedTrackerValues[i]);
            }
            DirectGlExecutor.EXECUTOR.getError();
        } finally {
            installedField.set(null, previousEntry);
            GLStateManager.BYPASS_CACHE = savedBypass;
            GLStateManager.setDrawableGLHolder(savedHolder);
        }
    }

    @Test
    void allPixelStoreQueriesAnswerRecordedValuesAcrossEntrances() throws Exception {
        for (int pname : PNAMES) {
            callGlsm(pname, defaultValue(pname));
        }
        for (int pname : PNAMES) {
            assertEquals(defaultValue(pname), GLSMQueries.glGetInteger(pname), "default via GLSM");
            assertEquals(defaultValue(pname), DirectGlExecutor.EXECUTOR.getInteger(pname), "default via executor");
            assertEquals(defaultValue(pname), DirectGlCaptureEntry.getInteger(pname), "default via capture");
        }

        for (int pname : PNAMES) {
            int value = sampleValue(pname);
            callGlsm(pname, value);
            assertAllQueries(pname, value, "GLSM set");
        }

        for (int pname : PNAMES) {
            int value = secondSampleValue(pname);
            dispatch("glPixelStorei", pname, value);
            assertAllQueries(pname, value, "raw capture set");
        }

        dispatch("glPixelStoref", GL11.GL_PACK_ALIGNMENT, Float.floatToRawIntBits(1.0f));
        assertAllQueries(GL11.GL_PACK_ALIGNMENT, 1, "raw capture float set");

        ByteBuffer out = MemoryUtil.memAlloc(4);
        try {
            long address = MemoryUtil.memAddress(out);
            MemoryUtil.memPutInt(address, -1);
            assertTrue(DirectGlCaptureEntry.getIntegers(GL11.GL_PACK_ROW_LENGTH, address));
            assertEquals(secondSampleValue(GL11.GL_PACK_ROW_LENGTH), MemoryUtil.memGetInt(address));
            MemoryUtil.memPutFloat(address, -1.0f);
            DirectGlCaptureEntry.getFloats(GL11.GL_PACK_ROW_LENGTH, address, false);
            assertEquals((float) secondSampleValue(GL11.GL_PACK_ROW_LENGTH),
                    MemoryUtil.memGetFloat(address), 0.0f);
            dispatch("glPixelStorei", GL11.GL_PACK_SWAP_BYTES, 1);
            MemoryUtil.memPutByte(address, (byte) 0);
            DirectGlCaptureEntry.getBooleans(GL11.GL_PACK_SWAP_BYTES, address);
            assertEquals((byte) 1, MemoryUtil.memGetByte(address));
            dispatch("glPixelStorei", GL11.GL_PACK_SWAP_BYTES, 0);
            MemoryUtil.memPutByte(address, (byte) 1);
            DirectGlCaptureEntry.getBooleans(GL11.GL_PACK_SWAP_BYTES, address);
            assertEquals((byte) 0, MemoryUtil.memGetByte(address));
        } finally {
            MemoryUtil.memFree(out);
        }
    }

    @Test
    void illegalPixelStoreValuesRecordInvalidValueAndKeepPreviousState() throws Exception {
        for (int pname : PNAMES) {
            callGlsm(pname, sampleValue(pname));
        }
        DirectGlExecutor.EXECUTOR.getError();

        for (int pname : PNAMES) {
            if (PixelStoreState.isBooleanPname(pname)) {
                continue;
            }
            int beforeGlsm = GLSMQueries.glGetInteger(pname);
            int beforeExecutor = DirectGlExecutor.EXECUTOR.getInteger(pname);
            int beforeCapture = DirectGlCaptureEntry.getInteger(pname);
            int beforeBuffer = GlsmBufferState.current().pixelStore(pname);
            int illegal = illegalValue(pname);

            callGlsmRefusal(pname, illegal);
            assertRefused(pname, illegal, "GLSM", beforeGlsm, beforeExecutor, beforeCapture, beforeBuffer);

            dispatch("glPixelStorei", pname, illegal);
            assertRefused(pname, illegal, "raw capture", beforeGlsm, beforeExecutor, beforeCapture, beforeBuffer);
        }

        for (int pname : new int[] {GL11.GL_PACK_SWAP_BYTES, GL11.GL_PACK_LSB_FIRST,
                GL11.GL_UNPACK_SWAP_BYTES, GL11.GL_UNPACK_LSB_FIRST}) {
            callGlsm(pname, 2);
            assertAllQueries(pname, 1, "GLSM boolean normalization");
            dispatch("glPixelStorei", pname, 3);
            assertAllQueries(pname, 1, "raw capture boolean normalization");
        }
    }

    @Test
    void directStateOwnersRefuseIllegalPixelStoreValues() throws Exception {
        var ctor = DirectGlExecutor.class.getDeclaredConstructor();
        ctor.setAccessible(true);
        DirectGlExecutor fresh = ctor.newInstance();
        fresh.pixelStorei(GL11.GL_PACK_ALIGNMENT, 8);
        assertEquals(8, fresh.getInteger(GL11.GL_PACK_ALIGNMENT));
        fresh.pixelStorei(GL11.GL_PACK_ALIGNMENT, 3);
        assertEquals(GL_INVALID_VALUE, fresh.getError());
        assertEquals(8, fresh.getInteger(GL11.GL_PACK_ALIGNMENT));
        fresh.pixelStorei(GL11.GL_PACK_SWAP_BYTES, 2);
        assertEquals(0, fresh.getError());
        assertEquals(1, fresh.getInteger(GL11.GL_PACK_SWAP_BYTES),
                "boolean pixel-store values normalize nonzero to 1");
        fresh.pixelStorei(0x806D, -1); // GL_UNPACK_SKIP_IMAGES
        assertEquals(GL_INVALID_VALUE, fresh.getError());
        assertEquals(0, fresh.getInteger(0x806D));

        GlsmBufferState buffers = GlsmBufferState.current();
        int before = buffers.pixelStore(GL11.GL_UNPACK_ALIGNMENT);
        DirectGlExecutor.EXECUTOR.getError();
        assertFalse(buffers.pixelStore(GL11.GL_UNPACK_ALIGNMENT, 3));
        assertEquals(GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError());
        assertEquals(before, buffers.pixelStore(GL11.GL_UNPACK_ALIGNMENT));
        assertTrue(PixelUnpackState.current().pixelStore(GL11.GL_UNPACK_SWAP_BYTES, 2));
        assertEquals(0, DirectGlExecutor.EXECUTOR.getError());
        assertEquals(1, PixelUnpackState.current().pixelStoreValue(GL11.GL_UNPACK_SWAP_BYTES),
                "boolean pixel-store values normalize nonzero to 1");
    }

    private void assertAllQueries(int pname, int value, String context) {
        assertEquals(value, GLSMQueries.glGetInteger(pname), context + ": GLSM integer 0x" + Integer.toHexString(pname));
        assertEquals((float) value, GLSMQueries.glGetFloat(pname), 0.0f,
                context + ": GLSM float 0x" + Integer.toHexString(pname));
        assertEquals(value != 0, GLSMQueries.glGetBoolean(pname), context + ": GLSM boolean 0x" + Integer.toHexString(pname));
        assertEquals(value, DirectGlExecutor.EXECUTOR.getInteger(pname), context + ": executor integer");
        assertEquals((float) value, DirectGlExecutor.EXECUTOR.getFloat(pname), 0.0f, context + ": executor float");
        assertEquals(value != 0, DirectGlExecutor.EXECUTOR.getBoolean(pname), context + ": executor boolean");
        assertEquals(value, DirectGlCaptureEntry.getInteger(pname), context + ": capture integer");
        assertEquals(value, GlsmBufferState.current().pixelStore(pname), context + ": buffer state");
    }

    private void assertRefused(int pname, int illegal, String route, int beforeGlsm, int beforeExecutor,
                               int beforeCapture, int beforeBuffer) {
        String label = route + " 0x" + Integer.toHexString(pname) + "=" + illegal;
        assertEquals(GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(), label + " records GL_INVALID_VALUE");
        assertEquals(0, DirectGlExecutor.EXECUTOR.getError(), label + " error is read-and-clear");
        assertEquals(beforeGlsm, GLSMQueries.glGetInteger(pname), label + " keeps GLSM answer");
        assertEquals(beforeExecutor, DirectGlExecutor.EXECUTOR.getInteger(pname), label + " keeps executor answer");
        assertEquals(beforeCapture, DirectGlCaptureEntry.getInteger(pname), label + " keeps capture answer");
        assertEquals(beforeBuffer, GlsmBufferState.current().pixelStore(pname), label + " keeps buffer state");
    }

    private static void callGlsm(int pname, int value) {
        DirectGlExecutor.EXECUTOR.getError();
        GLSMTextures.glPixelStorei(pname, value);
        assertEquals(0, DirectGlExecutor.EXECUTOR.getError(), "valid glPixelStorei records no error");
    }

    private static void callGlsmRefusal(int pname, int value) {
        DirectGlExecutor.EXECUTOR.getError();
        GLSMTextures.glPixelStorei(pname, value);
    }

    private static int defaultValue(int pname) {
        return pname == GL11.GL_PACK_ALIGNMENT || pname == GL11.GL_UNPACK_ALIGNMENT ? 4 : 0;
    }

    private static int sampleValue(int pname) {
        switch (pname) {
            case GL11.GL_PACK_SWAP_BYTES, GL11.GL_PACK_LSB_FIRST,
                 GL11.GL_UNPACK_SWAP_BYTES, GL11.GL_UNPACK_LSB_FIRST:
                return 1;
            case GL11.GL_PACK_ALIGNMENT, GL11.GL_UNPACK_ALIGNMENT:
                return 2;
            default:
                return 5;
        }
    }

    private static int secondSampleValue(int pname) {
        switch (pname) {
            case GL11.GL_PACK_SWAP_BYTES, GL11.GL_PACK_LSB_FIRST,
                 GL11.GL_UNPACK_SWAP_BYTES, GL11.GL_UNPACK_LSB_FIRST:
                return 0;
            case GL11.GL_PACK_ALIGNMENT, GL11.GL_UNPACK_ALIGNMENT:
                return 8;
            default:
                return 7;
        }
    }

    private static int illegalValue(int pname) {
        switch (pname) {
            case GL11.GL_PACK_ALIGNMENT, GL11.GL_UNPACK_ALIGNMENT:
                return 3;
            case GL11.GL_PACK_SWAP_BYTES, GL11.GL_PACK_LSB_FIRST,
                 GL11.GL_UNPACK_SWAP_BYTES, GL11.GL_UNPACK_LSB_FIRST:
                return 2;
            default:
                return -1;
        }
    }

    private void dispatch(String name, long... callArgs) throws Exception {
        var dispatch = DirectGlCaptureEntry.class.getDeclaredMethod(
                "dispatchArgs", GlFn.class, long[].class);
        dispatch.setAccessible(true);
        long[] args = new long[16];
        System.arraycopy(callArgs, 0, args, 0, callArgs.length);
        dispatch.invoke(stub, DirectGlCaptureEntry.row(
                DirectGlCaptureEntry.ids().get(name)), args);
    }
}
