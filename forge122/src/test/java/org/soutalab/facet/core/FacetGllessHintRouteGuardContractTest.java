package org.soutalab.facet.core;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.lang.reflect.Field;

import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.soutalab.facet.core.state.LightStateRegister;
import org.soutalab.facet.glcompat.DirectGlDispatcher;
import org.soutalab.facet.glcompat.DisplayListManager;
import org.soutalab.facet.glcompat.GLContextState;
import org.soutalab.facet.glcompat.GLStateManager;
import org.soutalab.facet.glcompat.GLSMFramebuffer;
import org.soutalab.facet.glcompat.GLSMTextures;
import org.soutalab.facet.glcompat.backend.DirectGlExecutor;
import org.soutalab.facet.glcompat.capture.DirectGlCaptureEntry;
import org.soutalab.facet.glcompat.texture.TextureInfoCache;
import org.soutalab.facet.vulkan.FramebufferBindings;
import org.soutalab.facet.vulkan.GlsmNameLedger;
import org.soutalab.facet.vulkan.NativeTextureBindings;
import org.soutalab.facet.vulkan.lane2.Lane2StateMirror;
import org.soutalab.facet.vulkan.lane2.RenderStateTable;

/**
 * The hint's raw routes keep the same refusal contract as the capture dispatch: an invalid
 * framebuffer target, active texture unit or proxy texture bind records the GL error and
 * leaves the raw draw/window ledgers, native bindings, single table and executor store
 * unchanged; glUseProgram under GL_COMPILE stays a recording-only call.
 */
final class FacetGllessHintRouteGuardContractTest {

    private static final int GL_TEXTURE0 = GL13.GL_TEXTURE0;
    private static final int GL_TEXTURE_2D = GL11.GL_TEXTURE_2D;
    private static final int GL_PROXY_TEXTURE_2D = GL11.GL_PROXY_TEXTURE_2D;
    private static final int GL_TEXTURE_BINDING_2D = GL11.GL_TEXTURE_BINDING_2D;
    private static final int GL_FRAMEBUFFER = 0x8D40;
    private static final int GL_DRAW_FRAMEBUFFER = 0x8CA9;
    private static final int GL_READ_FRAMEBUFFER = 0x8CA8;
    private static final int GL_INVALID_ENUM = 0x0500;
    private static final int GL_NO_ERROR = 0;
    private static final int GL_COMPILE = 0x1300;
    private static final int BAD_TARGET = 0x0DE1;
    private static final int LIST_ID = 780294;

    @Test
    void hintFramebufferBindRefusesInvalidTargetAndKeepsRawDraw() throws Exception {
        FramebufferBindings bindings = FramebufferBindings.current();
        int savedDraw = bindings.drawFramebuffer();
        int savedRead = bindings.readFramebuffer();
        GLContextState ctx = GLStateManager.ctx();
        int savedCtxDraw = ctx.drawFramebuffer;
        int savedCtxRead = ctx.readFramebuffer;
        Field rawDraw = FacetGllessHint.class.getDeclaredField("rawDrawFramebuffer");
        rawDraw.setAccessible(true);
        int savedRawDraw = rawDraw.getInt(null);
        Field installed = DirectGlCaptureEntry.class.getDeclaredField("installed");
        installed.setAccessible(true);
        Object previousEntry = installed.get(null);
        try {
            installed.set(null, null);
            bindings.reset();
            rawDraw.setInt(null, 0);
            DirectGlExecutor.EXECUTOR.getError();

            FacetGllessHint.glBindFramebuffer(GL_FRAMEBUFFER, 10);
            assertEquals(10, bindings.drawFramebuffer(), "premise: the hint draw bind landed");
            assertEquals(10, bindings.readFramebuffer(), "premise: the hint read bind landed");
            assertEquals(10, ctx.drawFramebuffer, "premise: the GLSM draw target landed");
            assertEquals(10, ctx.readFramebuffer, "premise: the GLSM read target landed");
            assertEquals(10, rawDraw.getInt(null), "premise: the raw draw framebuffer tracked the bind");
            long serial = bindings.bindSerial();

            DirectGlExecutor.EXECUTOR.getError();
            FacetGllessHint.glBindFramebuffer(BAD_TARGET, 20);
            assertEquals(GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                    "an invalid hint framebuffer target records GL_INVALID_ENUM");
            assertEquals(serial, bindings.bindSerial(),
                    "an invalid hint framebuffer target must not bump the binding serial");
            assertEquals(10, bindings.drawFramebuffer(), "the draw binding must stay");
            assertEquals(10, bindings.readFramebuffer(), "the read binding must stay");
            assertEquals(10, ctx.drawFramebuffer, "the backend draw target must stay");
            assertEquals(10, ctx.readFramebuffer, "the backend read target must stay");
            assertEquals(10, rawDraw.getInt(null),
                    "the raw draw framebuffer must not be replaced by an invalid target");
        } finally {
            installed.set(null, previousEntry);
            GLSMFramebuffer.glBindFramebuffer(GL_DRAW_FRAMEBUFFER, savedCtxDraw);
            GLSMFramebuffer.glBindFramebuffer(GL_READ_FRAMEBUFFER, savedCtxRead);
            bindings.reset();
            if (savedDraw != 0 || savedRead != 0) {
                bindings.bind(GL_DRAW_FRAMEBUFFER, savedDraw);
                bindings.bind(GL_READ_FRAMEBUFFER, savedRead);
            }
            rawDraw.setInt(null, savedRawDraw);
            DirectGlExecutor.EXECUTOR.getError();
        }
    }

    @Test
    void hintTextureRoutesRefuseProxyAndInvalidUnitWithoutMovingMirrors() {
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
            FacetGllessHint.glActiveTexture(GL_TEXTURE0);
            FacetGllessHint.glBindTexture(GL_TEXTURE_2D, baseline);
            assertEquals(baseline, ledger.texture2d(0), "premise: the hint bind reached the native ledger");
            assertEquals(baseline, table.boundTextureId(0), "premise: the hint bind reached the table");
            assertEquals(baseline, DirectGlExecutor.EXECUTOR.getInteger(GL_TEXTURE_BINDING_2D),
                    "premise: the hint bind reached the executor");

            DirectGlExecutor.EXECUTOR.getError();
            FacetGllessHint.glActiveTexture(GL_TEXTURE0 + GLStateManager.MAX_TEXTURE_UNITS);
            assertEquals(GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                    "an invalid hint active unit records GL_INVALID_ENUM");
            assertEquals(0, GLSMTextures.getActiveTextureUnit(), "the GLSM active unit must stay");
            assertEquals(0, ledger.activeUnit(), "the native active unit must stay");
            assertEquals(0, table.activeTextureUnit(), "the table active unit must stay");
            assertEquals(baseline, DirectGlExecutor.EXECUTOR.getInteger(GL_TEXTURE_BINDING_2D),
                    "the executor active-unit store must stay");

            DirectGlExecutor.EXECUTOR.getError();
            FacetGllessHint.glBindTexture(GL_PROXY_TEXTURE_2D, attempted);
            assertEquals(GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                    "a hint proxy bind records GL_INVALID_ENUM");
            assertEquals(baseline, ledger.lastBoundTexture(),
                    "the hint proxy bind must not move the native last-bound name");
            assertEquals(-1, ledger.boundTexture(GL_PROXY_TEXTURE_2D),
                    "the hint proxy bind must not enter the native target map");
            assertEquals(baseline, ledger.texture2d(0), "the native unit binding must stay");
            assertEquals(baseline, table.boundTextureId(0), "the table binding must stay");
            assertEquals(baseline, DirectGlExecutor.EXECUTOR.getInteger(GL_TEXTURE_BINDING_2D),
                    "the executor binding map must stay");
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
            retireTexture(baseline);
            retireTexture(attempted);
            DirectGlExecutor.EXECUTOR.getError();
            GLStateManager.BYPASS_CACHE = savedBypass;
            DirectGlDispatcher.attachRegister(previousRegister);
        }
    }

    @Test
    void hintUseProgramCompileDoesNotMoveLiveProgram() {
        boolean savedBypass = GLStateManager.BYPASS_CACHE;
        GLContextState ctx = GLStateManager.ctx();
        int savedActiveProgram = ctx.activeProgram;
        int savedProgramGeneration = ctx.programGeneration;
        int savedCurrentProgram = DirectGlExecutor.EXECUTOR.currentProgram();
        int savedGuestProgram = DirectGlExecutor.EXECUTOR.guestProgram();
        LightStateRegister register = Lane2StateMirror.current().register();
        int savedRegisterProgram = register.activeProgramId();
        LightStateRegister previousRegister = DirectGlDispatcher.register();
        try {
            GLStateManager.BYPASS_CACHE = false;
            DirectGlDispatcher.attachRegister(null);
            register.setActiveProgramId(51);
            DirectGlExecutor.EXECUTOR.setGuestProgram(51);
            ctx.activeProgram = 0;
            FacetGllessHint.glUseProgram(51);
            assertEquals(51, register.activeProgramId(), "premise: the hint useProgram published");

            DisplayListManager.glNewList(LIST_ID, GL_COMPILE);
            FacetGllessHint.glUseProgram(52);
            DisplayListManager.glEndList();
            assertEquals(51, register.activeProgramId(),
                    "GL_COMPILE must not publish the hint's recorded program");
            assertEquals(51, DirectGlExecutor.EXECUTOR.guestProgram(),
                    "GL_COMPILE must not move the live guest program");

            DisplayListManager.glCallList(LIST_ID);
            assertEquals(52, DirectGlExecutor.EXECUTOR.guestProgram(),
                    "replaying the list still executes the hint's recorded program selection");
            assertEquals(GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError());
        } finally {
            DisplayListManager.glDeleteLists(LIST_ID, 1);
            DisplayListManager.abortIfLeaked();
            DirectGlDispatcher.attachRegister(previousRegister);
            register.setActiveProgramId(savedRegisterProgram);
            DirectGlExecutor.EXECUTOR.useGuestProgram(savedGuestProgram);
            DirectGlExecutor.EXECUTOR.useProgram(savedCurrentProgram);
            ctx.activeProgram = savedActiveProgram;
            ctx.programGeneration = savedProgramGeneration;
            DirectGlExecutor.EXECUTOR.getError();
            GLStateManager.BYPASS_CACHE = savedBypass;
        }
    }

    @Test
    void hintGetClipPlaneRefusesUndefinedPlaneAndNullOut() {
        DirectGlExecutor.EXECUTOR.getError();
        try {
            // A null out pointer converges on the GLSM guard instead of
            // being dropped: an undefined plane records GL_INVALID_ENUM and
            // a defined one records GL_INVALID_VALUE.
            FacetGllessHint.glGetClipPlanePtr(0x3008, 0L);
            assertEquals(GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                    "hint glGetClipPlane with an undefined plane and null out"
                            + " records GL_INVALID_ENUM");
            FacetGllessHint.glGetClipPlanePtr(0x3000, 0L);
            assertEquals(0x0501, DirectGlExecutor.EXECUTOR.getError(),
                    "hint glGetClipPlane with a defined plane and null out"
                            + " records GL_INVALID_VALUE");

            java.nio.DoubleBuffer out = org.lwjgl.system.MemoryUtil.memAllocDouble(4);
            try {
                out.put(9.0).put(8.0).put(7.0).put(6.0).flip();
                FacetGllessHint.glGetClipPlanePtr(0x2FFF, org.lwjgl.system.MemoryUtil.memAddress(out));
                assertEquals(GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                        "hint glGetClipPlane with an undefined plane records GL_INVALID_ENUM");
                assertEquals(9.0, out.get(0), "a refused hint getter writes nothing");
                assertEquals(6.0, out.get(3), "a refused hint getter writes nothing");
            } finally {
                org.lwjgl.system.MemoryUtil.memFree(out);
            }
        } finally {
            DirectGlExecutor.EXECUTOR.getError();
        }
    }

    private static void retireTexture(int texture) {
        if (texture == 0) {
            return;
        }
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
