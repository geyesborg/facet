package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.soutalab.facet.core.state.LightStateRegister;
import org.soutalab.facet.glcompat.backend.DirectGlExecutor;
import org.soutalab.facet.glcompat.capture.DirectGlCaptureEntry;
import org.soutalab.facet.glcompat.capture.GlFn;
import org.soutalab.facet.glcompat.texture.TextureInfoCache;
import org.soutalab.facet.vulkan.GlsmNameLedger;
import org.soutalab.facet.vulkan.NativeTextureBindings;
import org.soutalab.facet.vulkan.lane2.RenderStateTable;

/**
 * The active-texture unit is an enum range check as well as a cache write: an invalid
 * unit must record GL_INVALID_ENUM and leave the GLSM unit, the executor store and the
 * Lane 2 ledgers unchanged, so the next bind/enable never indexes past the unit table.
 * The display-list convention is the same as the other GLSM refusals: recorded under
 * GL_COMPILE without an error, refused with GL_INVALID_ENUM on replay.
 */
final class GLSMTextureUnitGuardContractTest {

    private static final int GL_TEXTURE0 = GL13.GL_TEXTURE0;
    private static final int GL_TEXTURE_2D = GL11.GL_TEXTURE_2D;
    private static final int GL_TEXTURE_BINDING_2D = GL11.GL_TEXTURE_BINDING_2D;
    private static final int GL_INVALID_ENUM = GL11.GL_INVALID_ENUM;
    private static final int GL_NO_ERROR = GL11.GL_NO_ERROR;
    private static final int GL_COMPILE = GL11.GL_COMPILE;
    private static final int LIST_ID = 780290;

    @Test
    void invalidActiveTextureUnitRecordsInvalidEnumAndLeavesStateBindable() {
        boolean savedBypass = GLStateManager.BYPASS_CACHE;
        int savedUnit = GLSMTextures.getActiveTextureUnit();
        int savedNativeUnit = NativeTextureBindings.current().activeUnit();
        int savedTableUnit = RenderStateTable.current().activeTextureUnit();
        boolean savedUnit0Enabled = GLSMTextures.getTextures().getTextureUnitStates(0).isEnabled();
        int savedGlsm2d = GLSMTextures.getBoundTextureForServerState(Math.max(0, savedUnit));
        int tex = 0;
        boolean savedSplash = splashComplete();
        try {
            setSplashComplete(true);
            GLStateManager.BYPASS_CACHE = false;
            GLSMTextures.glActiveTexture(GL_TEXTURE0);
            DirectGlExecutor.EXECUTOR.activeTexture(GL_TEXTURE0);
            tex = GLSMTextures.glGenTextures();
            final int boundTex = tex;
            GLSMTextures.glBindTexture(GL_TEXTURE_2D, tex);
            DirectGlExecutor.EXECUTOR.getError();

            int badHigh = GL_TEXTURE0 + GLStateManager.MAX_TEXTURE_UNITS;
            for (int bad : new int[] {GL_TEXTURE0 - 1, badHigh}) {
                assertDoesNotThrow(() -> GLSMTextures.glActiveTexture(bad));
                assertEquals(GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                        "glActiveTexture(0x" + Integer.toHexString(bad)
                                + ") must record GL_INVALID_ENUM");
                assertEquals(0, GLSMTextures.getActiveTextureUnit(),
                        "a refused unit must not move the GLSM active unit");
                assertEquals(tex, DirectGlExecutor.EXECUTOR.getInteger(GL_TEXTURE_BINDING_2D),
                        "a refused unit must not move the executor's active-unit store");
                assertDoesNotThrow(() -> {
                    GLSMTextures.glBindTexture(GL_TEXTURE_2D, boundTex);
                    GLSMTextures.enableTexture();
                });
                assertEquals(tex, GLSMTextures.getTextures().getTextureUnitBindings(0).getBinding(),
                        "the bind after a refused unit still lands on the previous unit");
            }
        } finally {
            GLSMTextures.glActiveTexture(GL_TEXTURE0);
            if (savedUnit0Enabled) GLSMTextures.enableTexture(); else GLSMTextures.disableTexture();
            GLSMTextures.glBindTexture(GL_TEXTURE_2D, 0);
            GLSMTextures.glActiveTexture(GL_TEXTURE0 + Math.max(0, savedUnit));
            NativeTextureBindings.current().activeUnit(savedNativeUnit);
            RenderStateTable.current().setActiveTextureUnit(savedTableUnit);
            DirectGlExecutor.EXECUTOR.activeTexture(GL_TEXTURE0 + Math.max(0, savedUnit));
            if (savedGlsm2d >= 0) {
                GLSMTextures.glBindTexture(GL_TEXTURE_2D, savedGlsm2d);
                DirectGlExecutor.EXECUTOR.bindTexture(GL_TEXTURE_2D, savedGlsm2d);
            }
            retireTexture(tex);
            DirectGlExecutor.EXECUTOR.getError();
            GLStateManager.BYPASS_CACHE = savedBypass;
            setSplashComplete(savedSplash);
        }
    }

    @Test
    void invalidActiveTextureUnitInDisplayListErrorsOnReplayNotCompile() {
        boolean savedBypass = GLStateManager.BYPASS_CACHE;
        int savedUnit = GLSMTextures.getActiveTextureUnit();
        try {
            GLStateManager.BYPASS_CACHE = false;
            GLSMTextures.glActiveTexture(GL_TEXTURE0);
            DirectGlExecutor.EXECUTOR.activeTexture(GL_TEXTURE0);
            DirectGlExecutor.EXECUTOR.getError();
            int bad = GL_TEXTURE0 + GLStateManager.MAX_TEXTURE_UNITS;

            DisplayListManager.glNewList(LIST_ID, GL_COMPILE);
            GLSMTextures.glActiveTexture(bad);
            DisplayListManager.glEndList();
            assertEquals(GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                    "compiling a refused active-unit call records no error");
            assertEquals(0, GLSMTextures.getActiveTextureUnit(),
                    "compile must not move the active unit");

            DisplayListManager.glCallList(LIST_ID);
            assertEquals(GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                    "replaying a refused active-unit call records GL_INVALID_ENUM");
            assertEquals(0, GLSMTextures.getActiveTextureUnit(),
                    "replaying a refused active-unit call leaves the unit unchanged");
        } finally {
            DisplayListManager.glDeleteLists(LIST_ID, 1);
            DisplayListManager.abortIfLeaked();
            GLSMTextures.glActiveTexture(GL_TEXTURE0 + Math.max(0, savedUnit));
            DirectGlExecutor.EXECUTOR.activeTexture(GL_TEXTURE0 + Math.max(0, savedUnit));
            DirectGlExecutor.EXECUTOR.getError();
            GLStateManager.BYPASS_CACHE = savedBypass;
        }
    }

    @Test
    void rawActiveTextureRouteRefusesInvalidUnitWithoutMovingMirrors() {
        boolean savedBypass = GLStateManager.BYPASS_CACHE;
        int savedUnit = GLSMTextures.getActiveTextureUnit();
        NativeTextureBindings ledger = NativeTextureBindings.current();
        int savedNativeUnit = ledger.activeUnit();
        int savedLastBound = ledger.lastBoundTexture();
        int[] savedLedgerBindings = new int[NativeTextureBindings.UNIT_COUNT];
        RenderStateTable table = RenderStateTable.current();
        int savedTableUnit = table.activeTextureUnit();
        int[] savedTableBindings = new int[RenderStateTable.TEXTURE_UNITS];
        LightStateRegister previousRegister = DirectGlDispatcher.register();
        int savedGlsm2d = GLSMTextures.getBoundTextureForServerState(Math.max(0, savedUnit));
        int tex = 0;
        try {
            GLStateManager.BYPASS_CACHE = false;
            DirectGlDispatcher.attachRegister(null);
            GLSMTextures.glActiveTexture(GL_TEXTURE0);
            DirectGlExecutor.EXECUTOR.activeTexture(GL_TEXTURE0);
            ledger.activeUnit(0);
            table.setActiveTextureUnit(0);
            for (int unit = 0; unit < savedLedgerBindings.length; unit++) savedLedgerBindings[unit] = ledger.texture2d(unit);
            for (int unit = 0; unit < savedTableBindings.length; unit++) savedTableBindings[unit] = table.boundTextureId(unit);
            tex = GLSMTextures.glGenTextures();
            final int boundTex = tex;
            DirectGlCaptureEntry.bindTextureRoute(GL_TEXTURE_2D, tex);
            assertEquals(tex, ledger.texture2d(0), "premise: the baseline bind reached the native ledger");
            assertEquals(tex, table.boundTextureId(0), "premise: the baseline bind reached the table");
            DirectGlExecutor.EXECUTOR.getError();

            int bad = GL_TEXTURE0 + GLStateManager.MAX_TEXTURE_UNITS;
            assertDoesNotThrow(() -> DirectGlCaptureEntry.activeTextureRoute(bad));
            assertEquals(GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                    "the raw active-unit route must record GL_INVALID_ENUM");
            assertEquals(0, GLSMTextures.getActiveTextureUnit(),
                    "the raw route must leave the GLSM active unit unchanged");
            assertEquals(0, ledger.activeUnit(),
                    "the raw route must not move the native ledger's active unit");
            assertEquals(0, table.activeTextureUnit(),
                    "the raw route must not move the single table's active unit");
            assertEquals(tex, DirectGlExecutor.EXECUTOR.getInteger(GL_TEXTURE_BINDING_2D),
                    "the raw route must not move the executor's active-unit store");
            assertDoesNotThrow(() -> DirectGlCaptureEntry.bindTextureRoute(GL_TEXTURE_2D, boundTex));
            assertEquals(tex, ledger.texture2d(0), "the next raw bind still lands on unit 0");
        } finally {
            DirectGlCaptureEntry.bindTextureRoute(GL_TEXTURE_2D, 0);
            GLSMTextures.glBindTexture(GL_TEXTURE_2D, 0);
            GLSMTextures.glActiveTexture(GL_TEXTURE0 + Math.max(0, savedUnit));
            DirectGlExecutor.EXECUTOR.activeTexture(GL_TEXTURE0 + Math.max(0, savedUnit));
            if (savedGlsm2d >= 0) {
                GLSMTextures.glBindTexture(GL_TEXTURE_2D, savedGlsm2d);
                DirectGlExecutor.EXECUTOR.bindTexture(GL_TEXTURE_2D, savedGlsm2d);
            }
            ledger.noteBoundTexture(GL_TEXTURE_2D, savedLastBound);
            for (int unit = 0; unit < savedLedgerBindings.length; unit++) {
                ledger.activeUnit(unit);
                ledger.bindTexture2d(savedLedgerBindings[unit]);
            }
            ledger.activeUnit(savedNativeUnit);
            for (int unit = 0; unit < savedTableBindings.length; unit++) {
                table.bindTexture(unit, savedTableBindings[unit]);
            }
            table.setActiveTextureUnit(savedTableUnit);
            retireTexture(tex);
            DirectGlExecutor.EXECUTOR.getError();
            GLStateManager.BYPASS_CACHE = savedBypass;
            DirectGlDispatcher.attachRegister(previousRegister);
        }
    }

    @Test
    void captureActiveTextureDispatchRefusesInvalidUnitWithoutMovingNativeLedger() throws Exception {
        boolean savedBypass = GLStateManager.BYPASS_CACHE;
        int savedUnit = GLSMTextures.getActiveTextureUnit();
        NativeTextureBindings ledger = NativeTextureBindings.current();
        int savedNativeUnit = ledger.activeUnit();
        int savedLastBound = ledger.lastBoundTexture();
        int[] savedLedgerBindings = new int[NativeTextureBindings.UNIT_COUNT];
        LightStateRegister previousRegister = DirectGlDispatcher.register();
        Field installed = DirectGlCaptureEntry.class.getDeclaredField("installed");
        installed.setAccessible(true);
        Object previousEntry = installed.get(null);
        int savedGlsm2d = GLSMTextures.getBoundTextureForServerState(Math.max(0, savedUnit));
        int tex = 0;
        try {
            var ctor = DirectGlCaptureEntry.class.getDeclaredConstructor();
            ctor.setAccessible(true);
            installed.set(null, ctor.newInstance());
            DirectGlDispatcher.attachRegister(null);
            GLStateManager.BYPASS_CACHE = false;
            GLSMTextures.glActiveTexture(GL_TEXTURE0);
            DirectGlExecutor.EXECUTOR.activeTexture(GL_TEXTURE0);
            ledger.activeUnit(0);
            for (int unit = 0; unit < savedLedgerBindings.length; unit++) savedLedgerBindings[unit] = ledger.texture2d(unit);
            tex = GLSMTextures.glGenTextures();
            GLSMTextures.glBindTexture(GL_TEXTURE_2D, tex);
            DirectGlExecutor.EXECUTOR.getError();

            call("glActiveTexture", GL_TEXTURE0 + GLStateManager.MAX_TEXTURE_UNITS);
            assertEquals(GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                    "the capture active-unit dispatch must record GL_INVALID_ENUM");
            assertEquals(0, GLSMTextures.getActiveTextureUnit(),
                    "the capture dispatch must leave the GLSM active unit unchanged");
            assertEquals(0, ledger.activeUnit(),
                    "the capture dispatch must not pre-write the native ledger");
            assertEquals(tex, DirectGlExecutor.EXECUTOR.getInteger(GL_TEXTURE_BINDING_2D),
                    "the capture dispatch must not move the executor's active-unit store");
        } finally {
            installed.set(null, previousEntry);
            DirectGlDispatcher.attachRegister(previousRegister);
            GLSMTextures.glBindTexture(GL_TEXTURE_2D, 0);
            GLSMTextures.glActiveTexture(GL_TEXTURE0 + Math.max(0, savedUnit));
            DirectGlExecutor.EXECUTOR.activeTexture(GL_TEXTURE0 + Math.max(0, savedUnit));
            if (savedGlsm2d >= 0) {
                GLSMTextures.glBindTexture(GL_TEXTURE_2D, savedGlsm2d);
                DirectGlExecutor.EXECUTOR.bindTexture(GL_TEXTURE_2D, savedGlsm2d);
            }
            ledger.noteBoundTexture(GL_TEXTURE_2D, savedLastBound);
            for (int unit = 0; unit < savedLedgerBindings.length; unit++) {
                ledger.activeUnit(unit);
                ledger.bindTexture2d(savedLedgerBindings[unit]);
            }
            ledger.activeUnit(savedNativeUnit);
            retireTexture(tex);
            DirectGlExecutor.EXECUTOR.getError();
            GLStateManager.BYPASS_CACHE = savedBypass;
        }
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

    private static void retireTexture(int texture) {
        if (texture == 0) {
            return;
        }
        GLSMTextureLifetime.resetForTesting();
        GlsmNameLedger.current().removeName(texture);
        if (TextureInfoCache.INSTANCE.peekInfo(texture) != null) {
            TextureInfoCache.INSTANCE.onDeleteTexture(texture);
        }
        NativeTextureBindings.current().delete(texture);
        NativeTextureBindings.current().forgetBoundTexture(texture);
        if (DirectGlExecutor.EXECUTOR.isTexture(texture)) {
            DirectGlExecutor.EXECUTOR.deleteTextures(texture);
        }
    }

    private static Field splashField() throws Exception {
        Field field = GLStateManager.class.getDeclaredField("splashComplete");
        field.setAccessible(true);
        return field;
    }

    private static boolean splashComplete() {
        try {
            return splashField().getBoolean(null);
        } catch (Exception failure) {
            throw new AssertionError(failure);
        }
    }

    private static void setSplashComplete(boolean value) {
        try {
            splashField().setBoolean(null, value);
        } catch (Exception failure) {
            throw new AssertionError(failure);
        }
    }
}
