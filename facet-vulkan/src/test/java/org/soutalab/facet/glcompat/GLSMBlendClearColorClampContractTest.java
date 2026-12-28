package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;
import org.soutalab.facet.glcompat.backend.DirectGlExecutor;
import org.soutalab.facet.glcompat.capture.DirectGlCaptureEntry;
import org.soutalab.facet.glcompat.capture.GlFn;
import org.soutalab.facet.vulkan.FramebufferClearState;
import org.soutalab.facet.vulkan.NativeRasterState;

/**
 * GL clamps every glBlendColor / glClearColor component to [0, 1] before
 * recording it, as it does the clear depth and alpha reference. The GLSM
 * setters recorded the raw value, so GL_BLEND_COLOR / GL_COLOR_CLEAR_VALUE
 * and the Lane 2 ledgers answered a colour no blend or clear ever used, and
 * a NaN component poisoned the recorded colour outright.
 */
final class GLSMBlendClearColorClampContractTest {

    private static float[] query(int pname) {
        float[] out = new float[4];
        GLSMQueries.glGetFloat(pname, out);
        return out;
    }

    @Test
    void outOfRangeComponentsClampAndNaNLeavesTheRecordedColoursStanding() throws Exception {
        boolean savedBypass = GLStateManager.BYPASS_CACHE;
        float[] savedBlend = query(GL14.GL_BLEND_COLOR);
        float[] savedClear = query(GL11.GL_COLOR_CLEAR_VALUE);
        NativeRasterState raster = NativeRasterState.current();
        float[] savedLedger = {raster.blendColorR(), raster.blendColorG(),
                raster.blendColorB(), raster.blendColorA()};
        FramebufferClearState latch = FramebufferClearState.current();
        float[] savedLatch = new float[4];
        latch.clearColor(savedLatch);
        Field installed = DirectGlCaptureEntry.class.getDeclaredField("installed");
        installed.setAccessible(true);
        Object previousInstalled = installed.get(null);
        int listId = 0;
        try {
            for (boolean bypass : new boolean[] {false, true}) {
                GLStateManager.BYPASS_CACHE = bypass;
                GLSMBlend.glBlendColor(0.25f, 0.5f, 0.75f, 1.0f);
                GLSMBlend.glBlendColor(Float.NaN, 0.0f, 0.0f, 0.0f);
                assertArrayEquals(new float[] {0.25f, 0.5f, 0.75f, 1.0f},
                        query(GL14.GL_BLEND_COLOR),
                        "a NaN blend component must not replace any recorded component"
                                + " (BYPASS_CACHE=" + bypass + ")");
                GLSMBlend.glBlendColor(2.5f, -0.5f, Float.POSITIVE_INFINITY,
                        Float.NEGATIVE_INFINITY);
                assertArrayEquals(new float[] {1.0f, 0.0f, 1.0f, 0.0f},
                        query(GL14.GL_BLEND_COLOR),
                        "blend components clamp to [0, 1] (BYPASS_CACHE=" + bypass + ")");

                GLSMBlend.glClearColor(0.125f, 0.375f, 0.625f, 0.875f);
                GLSMBlend.glClearColor(0.0f, 0.0f, Float.NaN, 0.0f);
                assertArrayEquals(new float[] {0.125f, 0.375f, 0.625f, 0.875f},
                        query(GL11.GL_COLOR_CLEAR_VALUE),
                        "a NaN clear component must not replace any recorded component"
                                + " (BYPASS_CACHE=" + bypass + ")");
                GLSMBlend.glClearColor(-2.0f, 3.0f, Float.NEGATIVE_INFINITY,
                        Float.POSITIVE_INFINITY);
                assertArrayEquals(new float[] {0.0f, 1.0f, 0.0f, 1.0f},
                        query(GL11.GL_COLOR_CLEAR_VALUE),
                        "clear components clamp to [0, 1] (BYPASS_CACHE=" + bypass + ")");
                float[] latched = new float[4];
                latch.clearColor(latched);
                assertArrayEquals(new float[] {0.0f, 1.0f, 0.0f, 1.0f}, latched,
                        "the clear latch agrees with the query");
            }
            GLStateManager.BYPASS_CACHE = false;

            // The transformer door writes the Lane 2 ledger directly with the
            // caller's raw values; the ledger clamps/refuses itself.
            NativeRasterState.glBlendColor(2.5f, -0.5f, 0.5f, 1.5f);
            assertEquals(1.0f, raster.blendColorR(), "the ledger clamps above 1");
            assertEquals(0.0f, raster.blendColorG(), "the ledger clamps below 0");
            assertEquals(0.5f, raster.blendColorB());
            assertEquals(1.0f, raster.blendColorA(), "the ledger clamps alpha above 1");
            NativeRasterState.glBlendColor(Float.NaN, 0.0f, 0.0f, 0.0f);
            assertEquals(1.0f, raster.blendColorR(), "NaN must not move the ledger");
            assertArrayEquals(new float[] {1.0f, 0.0f, 0.5f, 1.0f},
                    query(GL14.GL_BLEND_COLOR), "NaN must not move the recorded blend colour");

            // The shared latch stays raw: glClearBufferfv stores its caller
            // value there (float attachments clear unclamped, NaN included)
            // and restores the glClearColor value after, so clamp/refusal
            // must not live in the latch itself.
            latch.clearColor(2.5f, -0.5f, 0.5f, 1.5f);
            float[] latched = new float[4];
            latch.clearColor(latched);
            assertArrayEquals(new float[] {2.5f, -0.5f, 0.5f, 1.5f}, latched,
                    "the latch keeps a raw ClearBuffer value unclamped");
            latch.clearColor(Float.NaN, 0.25f, 0.5f, 0.75f);
            latch.clearColor(latched);
            assertEquals(Float.NaN, latched[0], "the latch keeps a raw NaN ClearBuffer value");
            assertEquals(0.25f, latched[1]);

            // The executor state paths (attrib/GLStateManager restores bypass
            // the GLSM setters) clamp/refuse instead, so tracker, ledger and
            // latch agree with the recorded colours.
            DirectGlExecutor.EXECUTOR.clearColor(2.5f, -0.5f, 0.5f, 1.5f);
            latch.clearColor(latched);
            assertArrayEquals(new float[] {1.0f, 0.0f, 0.5f, 1.0f}, latched,
                    "the executor clear-colour path clamps into the latch");
            long version = latch.version();
            DirectGlExecutor.EXECUTOR.clearColor(Float.NaN, 0.0f, 0.0f, 0.0f);
            assertEquals(version, latch.version(),
                    "a refused executor clear colour bumps no latch version");
            latch.clearColor(latched);
            assertArrayEquals(new float[] {1.0f, 0.0f, 0.5f, 1.0f}, latched,
                    "a NaN executor clear colour leaves the latch standing");
            DirectGlExecutor.EXECUTOR.blendColor(2.5f, -0.5f, 0.5f, 1.5f);
            assertEquals(1.0f, raster.blendColorR(), "the executor blend path clamps the ledger");
            assertEquals(0.0f, raster.blendColorG());
            DirectGlExecutor.EXECUTOR.blendColor(0.0f, Float.NaN, 0.0f, 0.0f);
            assertEquals(1.0f, raster.blendColorR(),
                    "a NaN executor blend colour leaves the ledger standing");

            // Raw capture route: both spellings forward to the GLSM setters.
            var ctor = DirectGlCaptureEntry.class.getDeclaredConstructor();
            ctor.setAccessible(true);
            installed.set(null, ctor.newInstance());
            call("glBlendColor", bits(2.5f), bits(-0.5f), bits(0.25f), bits(1.0f));
            assertArrayEquals(new float[] {1.0f, 0.0f, 0.25f, 1.0f},
                    query(GL14.GL_BLEND_COLOR), "the raw blend route clamps");
            call("glClearColor", bits(-0.5f), bits(2.5f), bits(0.25f), bits(1.0f));
            assertArrayEquals(new float[] {0.0f, 1.0f, 0.25f, 1.0f},
                    query(GL11.GL_COLOR_CLEAR_VALUE), "the raw clear route clamps");
            installed.set(null, previousInstalled);

            // Display list: compile records the raw call without moving state;
            // replay clamps the blend colour and refuses the NaN clear colour.
            GLSMBlend.glBlendColor(0.25f, 0.5f, 0.75f, 1.0f);
            GLSMBlend.glClearColor(0.125f, 0.375f, 0.625f, 0.875f);
            listId = GLSMDraws.glGenLists(1);
            DisplayListManager.glNewList(listId, GL11.GL_COMPILE);
            GLSMBlend.glBlendColor(2.5f, -0.5f, 0.5f, 1.5f);
            GLSMBlend.glClearColor(Float.NaN, 0.0f, 0.0f, 0.0f);
            DisplayListManager.glEndList();
            assertArrayEquals(new float[] {0.25f, 0.5f, 0.75f, 1.0f},
                    query(GL14.GL_BLEND_COLOR), "compiling must not move the blend colour");
            assertArrayEquals(new float[] {0.125f, 0.375f, 0.625f, 0.875f},
                    query(GL11.GL_COLOR_CLEAR_VALUE), "compiling must not move the clear colour");
            DisplayListManager.glCallList(listId);
            assertArrayEquals(new float[] {1.0f, 0.0f, 0.5f, 1.0f},
                    query(GL14.GL_BLEND_COLOR), "replay clamps the recorded blend colour");
            assertArrayEquals(new float[] {0.125f, 0.375f, 0.625f, 0.875f},
                    query(GL11.GL_COLOR_CLEAR_VALUE),
                    "replay refuses the recorded NaN clear colour");
        } finally {
            installed.set(null, previousInstalled);
            if (listId != 0) {
                DisplayListManager.glDeleteLists(listId, 1);
            }
            DisplayListManager.abortIfLeaked();
            GLStateManager.BYPASS_CACHE = false;
            GLSMBlend.glBlendColor(savedBlend[0], savedBlend[1], savedBlend[2], savedBlend[3]);
            GLSMBlend.glClearColor(savedClear[0], savedClear[1], savedClear[2], savedClear[3]);
            raster.blendColor(savedLedger[0], savedLedger[1], savedLedger[2], savedLedger[3]);
            latch.clearColor(savedLatch[0], savedLatch[1], savedLatch[2], savedLatch[3]);
            GLStateManager.BYPASS_CACHE = savedBypass;
            DirectGlExecutor.EXECUTOR.getError();
        }
    }

    private static long bits(float value) {
        return Float.floatToRawIntBits(value) & 0xFFFF_FFFFL;
    }

    private static void call(String name, long... callArgs) throws Exception {
        Method dispatch = DirectGlCaptureEntry.class.getDeclaredMethod(
                "dispatchArgs", GlFn.class, long[].class);
        dispatch.setAccessible(true);
        long[] args = new long[16];
        System.arraycopy(callArgs, 0, args, 0, callArgs.length);
        dispatch.invoke(DirectGlCaptureEntry.installed(),
                DirectGlCaptureEntry.row(DirectGlCaptureEntry.ids().get(name)), args);
    }
}
