package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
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
 * A proxy-target bind is GL_INVALID_ENUM and a deferred-delete name whose claimed target
 * contradicts the bind target is dropped; neither may write the native ledger, the single
 * table or the executor binding map first. The raw/capture routes mirror a bind only after
 * the GLSM face accepts it, and proxy refusals still record the display-list command so a
 * compiling list carries no error and replay records GL_INVALID_ENUM.
 */
final class GLSMTextureBindRefusalContractTest {

    private static final int GL_TEXTURE0 = GL13.GL_TEXTURE0;
    private static final int GL_TEXTURE_2D = GL11.GL_TEXTURE_2D;
    private static final int GL_TEXTURE_3D = GL12.GL_TEXTURE_3D;
    private static final int GL_PROXY_TEXTURE_2D = GL11.GL_PROXY_TEXTURE_2D;
    private static final int GL_TEXTURE_BINDING_2D = GL11.GL_TEXTURE_BINDING_2D;
    private static final int GL_INVALID_ENUM = GL11.GL_INVALID_ENUM;
    private static final int GL_NO_ERROR = GL11.GL_NO_ERROR;
    private static final int GL_COMPILE = GL11.GL_COMPILE;
    private static final int LIST_ID = 780291;

    @Test
    void proxyBindRecordsInvalidEnumAndCompiledReplayErrors() {
        boolean savedBypass = GLStateManager.BYPASS_CACHE;
        int savedUnit = GLSMTextures.getActiveTextureUnit();
        DirectGlExecutor.EXECUTOR.getError();
        int savedGlsm2d = GLSMTextures.getBoundTextureForServerState(Math.max(0, savedUnit));
        int baseline = 0;
        int attempted = 0;
        try {
            GLStateManager.BYPASS_CACHE = false;
            GLSMTextures.glActiveTexture(GL_TEXTURE0);
            DirectGlExecutor.EXECUTOR.activeTexture(GL_TEXTURE0);
            baseline = GLSMTextures.glGenTextures();
            attempted = GLSMTextures.glGenTextures();
            GLSMTextures.glBindTexture(GL_TEXTURE_2D, baseline);
            DirectGlExecutor.EXECUTOR.getError();

            GLSMTextures.glBindTexture(GL_PROXY_TEXTURE_2D, attempted);
            assertEquals(GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                    "a proxy-target bind must record GL_INVALID_ENUM");
            assertEquals(baseline, GLSMTextures.getTextures().getTextureUnitBindings(0).getBinding(),
                    "a refused proxy bind must leave the bound texture unchanged");

            DisplayListManager.glNewList(LIST_ID, GL_COMPILE);
            GLSMTextures.glBindTexture(GL_PROXY_TEXTURE_2D, attempted);
            DisplayListManager.glEndList();
            assertEquals(GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                    "compiling a refused proxy bind records no error");
            assertEquals(baseline, GLSMTextures.getTextures().getTextureUnitBindings(0).getBinding(),
                    "compiling must not execute the refused proxy bind");

            DisplayListManager.glCallList(LIST_ID);
            assertEquals(GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                    "replaying a refused proxy bind records GL_INVALID_ENUM");
            assertEquals(baseline, GLSMTextures.getTextures().getTextureUnitBindings(0).getBinding(),
                    "replaying must not install the refused proxy bind");
        } finally {
            DisplayListManager.glDeleteLists(LIST_ID, 1);
            DisplayListManager.abortIfLeaked();
            GLSMTextures.glActiveTexture(GL_TEXTURE0);
            GLSMTextures.glBindTexture(GL_TEXTURE_2D, 0);
            retireTexture(baseline);
            retireTexture(attempted);
            GLSMTextures.glActiveTexture(GL_TEXTURE0 + Math.max(0, savedUnit));
            DirectGlExecutor.EXECUTOR.activeTexture(GL_TEXTURE0 + Math.max(0, savedUnit));
            if (savedGlsm2d >= 0) {
                GLSMTextures.glBindTexture(GL_TEXTURE_2D, savedGlsm2d);
                DirectGlExecutor.EXECUTOR.bindTexture(GL_TEXTURE_2D, savedGlsm2d);
            }
            DirectGlExecutor.EXECUTOR.getError();
            GLStateManager.BYPASS_CACHE = savedBypass;
        }
    }

    @Test
    void rawProxyBindRouteLeavesMirrorsAndExecutorUnchanged() {
        assertRawRouteRefusal(true);
    }

    @Test
    void rawDeferredRejectBindRouteLeavesMirrorsAndExecutorUnchanged() {
        assertRawRouteRefusal(false);
    }

    private static void assertRawRouteRefusal(boolean proxy) {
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
        int baseline = 0;
        int attempted = 0;
        try {
            GLStateManager.BYPASS_CACHE = false;
            DirectGlDispatcher.attachRegister(null);
            GLSMTextures.glActiveTexture(GL_TEXTURE0);
            DirectGlExecutor.EXECUTOR.activeTexture(GL_TEXTURE0);
            ledger.activeUnit(0);
            table.setActiveTextureUnit(0);
            for (int unit = 0; unit < savedLedgerBindings.length; unit++) savedLedgerBindings[unit] = ledger.texture2d(unit);
            for (int unit = 0; unit < savedTableBindings.length; unit++) savedTableBindings[unit] = table.boundTextureId(unit);
            baseline = GLSMTextures.glGenTextures();
            attempted = GLSMTextures.glGenTextures();
            DirectGlCaptureEntry.bindTextureRoute(GL_TEXTURE_2D, baseline);
            DirectGlExecutor.EXECUTOR.getError();

            if (proxy) {
                DirectGlCaptureEntry.bindTextureRoute(GL_PROXY_TEXTURE_2D, attempted);
            } else {
                GLSMTextures.glBindTexture(GL_TEXTURE_3D, attempted);
                GLSMTextures.glBindTexture(GL_TEXTURE_3D, 0);
                GLSMTextures.glBindTexture(GL_TEXTURE_2D, baseline);
                GLSMTextures.glDeleteTextures(attempted);
                DirectGlExecutor.EXECUTOR.getError();
                DirectGlCaptureEntry.bindTextureRoute(GL_TEXTURE_2D, attempted);
            }
            int expectedError = proxy ? GL_INVALID_ENUM : GL_NO_ERROR;
            assertEquals(expectedError, DirectGlExecutor.EXECUTOR.getError(),
                    proxy ? "a raw proxy bind must record GL_INVALID_ENUM" : "a deferred reject keeps GL_NO_ERROR");
            assertMirrorsAtBaseline(ledger, table, baseline,
                    proxy ? "raw proxy bind" : "raw deferred-reject bind");

            if (proxy) {
                DisplayListManager.glNewList(LIST_ID, GL_COMPILE);
                DirectGlCaptureEntry.bindTextureRoute(GL_PROXY_TEXTURE_2D, attempted);
                DisplayListManager.glEndList();
                assertEquals(GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                        "compiling a raw proxy bind records no error");
                assertMirrorsAtBaseline(ledger, table, baseline, "compiled raw proxy bind");
                DisplayListManager.glCallList(LIST_ID);
                assertEquals(GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                        "replaying a raw proxy bind records GL_INVALID_ENUM");
                assertMirrorsAtBaseline(ledger, table, baseline, "replayed raw proxy bind");
            }
        } finally {
            DisplayListManager.glDeleteLists(LIST_ID, 1);
            DisplayListManager.abortIfLeaked();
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
            retireTexture(baseline);
            retireTexture(attempted);
            DirectGlExecutor.EXECUTOR.getError();
            GLStateManager.BYPASS_CACHE = savedBypass;
            DirectGlDispatcher.attachRegister(previousRegister);
        }
    }

    private static void assertMirrorsAtBaseline(NativeTextureBindings ledger, RenderStateTable table,
                                                int baseline, String message) {
        assertEquals(baseline, ledger.lastBoundTexture(), message + " must keep the native last-bound name");
        assertEquals(baseline, ledger.texture2d(0), message + " must keep the native unit binding");
        assertEquals(-1, ledger.boundTexture(GL_PROXY_TEXTURE_2D),
                message + " must not bind the proxy target in the native ledger");
        assertEquals(baseline, table.boundTextureId(0), message + " must keep the single-table binding");
        assertEquals(baseline, DirectGlExecutor.EXECUTOR.getInteger(GL_TEXTURE_BINDING_2D),
                message + " must keep the executor binding map");
    }

    @Test
    void captureBindTextureDispatchRefusesProxyAndDeferredBeforeNativeLedger() throws Exception {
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
        int baseline = 0;
        int attempted = 0;
        int deferred = 0;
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
            baseline = GLSMTextures.glGenTextures();
            attempted = GLSMTextures.glGenTextures();
            GLSMTextures.glBindTexture(GL_TEXTURE_2D, baseline);
            ledger.noteBoundTexture(GL_TEXTURE_2D, baseline);
            DirectGlExecutor.EXECUTOR.getError();

            call("glBindTexture", GL_PROXY_TEXTURE_2D, attempted);
            assertEquals(GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                    "the capture proxy bind must record GL_INVALID_ENUM");
            assertEquals(-1, ledger.boundTexture(GL_PROXY_TEXTURE_2D),
                    "the capture proxy bind must not pre-write the native ledger");
            assertEquals(baseline, ledger.lastBoundTexture(),
                    "the capture proxy bind must not move the native last-bound name");

            deferred = GLSMTextures.glGenTextures();
            GLSMTextures.glBindTexture(GL_TEXTURE_3D, deferred);
            GLSMTextures.glBindTexture(GL_TEXTURE_3D, 0);
            GLSMTextures.glBindTexture(GL_TEXTURE_2D, baseline);
            GLSMTextures.glDeleteTextures(deferred);
            DirectGlExecutor.EXECUTOR.getError();
            call("glBindTexture", GL_TEXTURE_2D, deferred);
            assertEquals(GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                    "the capture deferred-reject bind keeps GL_NO_ERROR");
            assertEquals(baseline, ledger.texture2d(0),
                    "the capture deferred-reject bind must not pre-write the native unit binding");
            assertEquals(baseline, DirectGlExecutor.EXECUTOR.getInteger(GL_TEXTURE_BINDING_2D),
                    "the capture deferred-reject bind must not move the executor binding map");
        } finally {
            installed.set(null, previousEntry);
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
            retireTexture(baseline);
            retireTexture(attempted);
            retireTexture(deferred);
            DirectGlExecutor.EXECUTOR.getError();
            GLStateManager.BYPASS_CACHE = savedBypass;
            DirectGlDispatcher.attachRegister(previousRegister);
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
}
