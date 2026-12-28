package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.soutalab.facet.core.state.RenderStateKey;
import org.soutalab.facet.glcompat.backend.DirectGlExecutor;
import org.soutalab.facet.glcompat.capture.DirectGlCaptureEntry;
import org.soutalab.facet.glcompat.states.BooleanState;
import org.soutalab.facet.vulkan.GlsmEnableState;
import org.soutalab.facet.vulkan.ImmediateFogState;
import org.soutalab.facet.vulkan.NativeRasterState;
import org.soutalab.facet.vulkan.NativeTextureBindings;
import org.soutalab.facet.vulkan.lane2.Lane2StateMirror;
import org.soutalab.facet.vulkan.lane2.RenderStateTable;

/**
 * Contract for the GLSM enable/disable front's mirroring into the direct-query and Lane 2
 * owners. A GLSM-route toggle must agree with the raw capability query and the Lane 2 records,
 * while display-list COMPILE moves nothing and replay applies every seat.
 */
class GLSMEnableMirrorContractTest {

    private static final int GL_ALPHA_TEST = 0x0BC0;
    private static final int GL_BLEND = 0x0BE2;
    private static final int GL_COLOR_LOGIC_OP = 0x0BF2;
    private static final int GL_CULL_FACE = 0x0B44;
    private static final int GL_DEPTH_TEST = 0x0B71;
    private static final int GL_FOG = 0x0B60;
    private static final int GL_LIGHTING = 0x0B50;
    private static final int GL_LIGHT0 = 0x4000;
    private static final int GL_POLYGON_OFFSET_FILL = 0x8037;
    private static final int GL_POLYGON_OFFSET_LINE = 0x2A02;
    private static final int GL_POLYGON_OFFSET_POINT = 0x2A01;
    private static final int GL_SCISSOR_TEST = 0x0C11;
    private static final int GL_STENCIL_TEST = 0x0B90;
    private static final int GL_TEXTURE_2D = 0x0DE1;
    private static final int GL_COLOR_MATERIAL = 0x0B57;
    private static final int GL_COMPILE = 0x1300;
    private static final int LIST_ID = 780901;

    private static final int[] CAPS = {
            GL_BLEND, GL_DEPTH_TEST, GL_ALPHA_TEST, GL_FOG, GL_CULL_FACE, GL_SCISSOR_TEST,
            GL_STENCIL_TEST, GL_COLOR_LOGIC_OP, GL_POLYGON_OFFSET_FILL,
            GL_POLYGON_OFFSET_LINE, GL_POLYGON_OFFSET_POINT, GL_LIGHTING, GL_LIGHT0,
            GL_TEXTURE_2D, GL_COLOR_MATERIAL,
    };

    private final boolean[] savedGlsm = new boolean[CAPS.length];
    private final boolean[] savedFlat = new boolean[CAPS.length];
    private final boolean[] savedTracker = new boolean[CAPS.length];
    private boolean savedRasterBlend;
    private boolean savedRasterCull;
    private boolean savedRasterStencil;
    private boolean savedRasterLogic;
    private boolean savedRasterScissor;
    private boolean savedRasterPolyFill;
    private boolean savedRasterPolyLine;
    private boolean savedRasterPolyPoint;
    private boolean savedTableBlend;
    private boolean savedTableDepth;
    private boolean savedTableAlpha;
    private boolean savedTableLighting;
    private boolean savedTableLight0;
    private boolean savedTableLight1;
    private boolean savedTableFog;
    private boolean savedFogOwner;
    private int savedTableUnit;
    private final boolean[] savedTableTexture2d = new boolean[RenderStateTable.TEXTURE_UNITS];
    private final boolean[] savedNativeTexture2d = new boolean[NativeTextureBindings.UNIT_COUNT];
    private int savedNativeUnit;
    private int savedCtxUnit;
    private int savedMirrorKey;
    private boolean savedMirrorBlend;
    private boolean savedMirrorDepth;
    private boolean savedMirrorTexture2d;
    private int savedFragmentGeneration;
    private Thread savedHolder;
    private boolean savedBypass;

    @BeforeEach
    void snapshotAndReset() {
        savedHolder = GLStateManager.getDrawableGLHolder();
        savedBypass = GLStateManager.BYPASS_CACHE;
        GLStateManager.setDrawableGLHolder(Thread.currentThread());
        GLStateManager.BYPASS_CACHE = false;
        NativeRasterState.current().beforeChange(null);
        for (int i = 0; i < CAPS.length; i++) {
            savedGlsm[i] = glsmState(CAPS[i]).isEnabled();
            savedFlat[i] = GlsmEnableState.current().enabled(CAPS[i]);
            savedTracker[i] = DirectGlExecutor.EXECUTOR.getBoolean(CAPS[i]);
        }
        NativeRasterState raster = NativeRasterState.current();
        savedRasterBlend = raster.blendEnabled();
        savedRasterCull = raster.cullEnabled();
        savedRasterStencil = raster.stencilTestEnabled();
        savedRasterLogic = raster.logicOpEnabled();
        savedRasterScissor = raster.scissorTest();
        savedRasterPolyFill = raster.polygonOffsetFillEnabled();
        savedRasterPolyLine = raster.polygonOffsetLineEnabled();
        savedRasterPolyPoint = raster.polygonOffsetPointEnabled();

        RenderStateTable table = RenderStateTable.current();
        savedTableBlend = table.blendEnabled();
        savedTableDepth = table.depthTestEnabled();
        savedTableAlpha = table.alphaTestEnabled();
        savedTableLighting = table.lightingEnabled();
        savedTableLight0 = table.lightEnabled(0);
        savedTableLight1 = table.lightEnabled(1);
        savedTableFog = table.fogEnabled();
        savedFogOwner = ImmediateFogState.current().enabled();
        savedTableUnit = table.activeTextureUnit();
        for (int unit = 0; unit < savedTableTexture2d.length; unit++) {
            savedTableTexture2d[unit] = table.texture2dEnabled(unit);
        }

        NativeTextureBindings bindings = NativeTextureBindings.current();
        savedNativeUnit = bindings.activeUnit();
        for (int unit = 0; unit < savedNativeTexture2d.length; unit++) {
            savedNativeTexture2d[unit] = bindings.enabled2d(unit);
        }
        savedCtxUnit = GLStateManager.ctx().activeTextureUnit.getValue();

        Lane2StateMirror mirror = Lane2StateMirror.current();
        savedMirrorKey = mirror.register().key().value();
        savedMirrorBlend = mirror.blendEnabled();
        savedMirrorDepth = mirror.register().key().depthTestEnabled();
        savedMirrorTexture2d = mirror.texture2dEnabled();
        savedFragmentGeneration = GLStateManager.ctx().fragmentGeneration;

        // Deterministic base: unit 0 active on both the table and the native ledger.
        bindings.activeUnit(0);
        RenderStateTable.current().setActiveTextureUnit(0);
        GLStateManager.ctx().activeTextureUnit.setValue(0);
    }

    @AfterEach
    void restoreAndDrain() {
        DisplayListManager.glDeleteLists(LIST_ID, 1);
        DisplayListManager.abortIfLeaked();
        for (int i = 0; i < CAPS.length; i++) {
            BooleanState state = glsmState(CAPS[i]);
            if (state.isEnabled() != savedGlsm[i]) {
                state.setEnabled(savedGlsm[i]);
            }
        }
        GLStateManager.ctx().fragmentGeneration = savedFragmentGeneration;
        GLStateManager.ctx().activeTextureUnit.setValue(savedCtxUnit);
        for (int i = 0; i < CAPS.length; i++) {
            if (DirectGlExecutor.EXECUTOR.getBoolean(CAPS[i]) != savedTracker[i]) {
                if (savedTracker[i]) {
                    DirectGlExecutor.EXECUTOR.enable(CAPS[i]);
                } else {
                    DirectGlExecutor.EXECUTOR.disable(CAPS[i]);
                }
            }
        }

        NativeRasterState raster = NativeRasterState.current();
        raster.blendEnabled(savedRasterBlend);
        raster.cullEnabled(savedRasterCull);
        raster.stencilTestEnabled(savedRasterStencil);
        raster.logicOpEnabled(savedRasterLogic);
        raster.scissorTest(savedRasterScissor);
        raster.polygonOffsetFillEnabled(savedRasterPolyFill);
        raster.polygonOffsetLineEnabled(savedRasterPolyLine);
        raster.polygonOffsetPointEnabled(savedRasterPolyPoint);

        ImmediateFogState.current().enabled(savedFogOwner);
        RenderStateTable table = RenderStateTable.current();
        table.setBlendEnabled(savedTableBlend);
        table.setDepthTestEnabled(savedTableDepth);
        table.setAlphaTestEnabled(savedTableAlpha);
        table.setLightingEnabled(savedTableLighting);
        table.setLightEnabled(0, savedTableLight0);
        table.setLightEnabled(1, savedTableLight1);
        table.setFogEnabled(savedTableFog);
        for (int unit = 0; unit < savedTableTexture2d.length; unit++) {
            table.setActiveTextureUnit(unit);
            table.setTexture2dEnabled(savedTableTexture2d[unit]);
        }
        table.setActiveTextureUnit(savedTableUnit);

        NativeTextureBindings bindings = NativeTextureBindings.current();
        for (int unit = 0; unit < savedNativeTexture2d.length; unit++) {
            bindings.enabled2d(unit, savedNativeTexture2d[unit]);
        }
        bindings.activeUnit(savedNativeUnit);

        Lane2StateMirror mirror = Lane2StateMirror.current();
        mirror.setBlendEnabled(savedMirrorBlend);
        mirror.setDepthTestEnabled(savedMirrorDepth);
        mirror.setTexture2dEnabled(savedMirrorTexture2d);
        mirror.register().setKey(new RenderStateKey(savedMirrorKey));

        for (int i = 0; i < CAPS.length; i++) {
            GlsmEnableState.current().set(CAPS[i], savedFlat[i]);
        }
        GLStateManager.BYPASS_CACHE = savedBypass;
        GLStateManager.setDrawableGLHolder(savedHolder);
        for (int i = 0; i < 32; i++) {
            if (DirectGlExecutor.EXECUTOR.getError() == GL11.GL_NO_ERROR) {
                break;
            }
        }
    }

    @Test
    void glsmEnableDisableMirrorsRawQueriesAndLane2Owners() {
        for (int cap : CAPS) {
            if (cap == GL_COLOR_MATERIAL) {
                continue; // enabling bakes live material state; its flat mirror is checked below
            }
            GLSMEnable.glDisable(cap);
            assertAgreement(cap, false, "after glDisable 0x" + Integer.toHexString(cap));
            GLSMEnable.glEnable(cap);
            assertAgreement(cap, true, "after glEnable 0x" + Integer.toHexString(cap));
            GLSMEnable.glDisable(cap);
            assertAgreement(cap, false, "after second glDisable 0x" + Integer.toHexString(cap));
        }
        GLSMEnable.glDisable(GL_COLOR_MATERIAL);
        assertFalse(GLSMEnable.glIsEnabled(GL_COLOR_MATERIAL));
        assertFalse(DirectGlCaptureEntry.sharedEnabled(GL_COLOR_MATERIAL));
        assertFalse(GlsmEnableState.current().enabled(GL_COLOR_MATERIAL));
    }

    @Test
    void directGlsmWrappersMirrorIntoOwners() {
        GLSMBlend.enableBlend();
        assertAgreement(GL_BLEND, true, "GLSMBlend.enableBlend");
        GLSMBlend.disableBlend();
        assertAgreement(GL_BLEND, false, "GLSMBlend.disableBlend");

        GLSMDepthStencilAlpha.enableDepthTest();
        assertAgreement(GL_DEPTH_TEST, true, "GLSMDepthStencilAlpha.enableDepthTest");
        GLSMDepthStencilAlpha.disableDepthTest();
        assertAgreement(GL_DEPTH_TEST, false, "GLSMDepthStencilAlpha.disableDepthTest");

        GLSMDepthStencilAlpha.enableAlphaTest();
        assertAgreement(GL_ALPHA_TEST, true, "GLSMDepthStencilAlpha.enableAlphaTest");
        GLSMDepthStencilAlpha.disableAlphaTest();
        assertAgreement(GL_ALPHA_TEST, false, "GLSMDepthStencilAlpha.disableAlphaTest");

        GLSMRasterizer.enableCull();
        assertAgreement(GL_CULL_FACE, true, "GLSMRasterizer.enableCull");
        GLSMRasterizer.disableCull();
        assertAgreement(GL_CULL_FACE, false, "GLSMRasterizer.disableCull");

        GLSMRasterizer.enableScissorTest();
        assertAgreement(GL_SCISSOR_TEST, true, "GLSMRasterizer.enableScissorTest");
        GLSMRasterizer.disableScissorTest();
        assertAgreement(GL_SCISSOR_TEST, false, "GLSMRasterizer.disableScissorTest");

        GLSMFog.enableFog();
        assertAgreement(GL_FOG, true, "GLSMFog.enableFog");
        GLSMFog.disableFog();
        assertAgreement(GL_FOG, false, "GLSMFog.disableFog");

        GLSMLighting.enableLighting();
        assertAgreement(GL_LIGHTING, true, "GLSMLighting.enableLighting");
        GLSMLighting.disableLighting();
        assertAgreement(GL_LIGHTING, false, "GLSMLighting.disableLighting");

        GLSMLighting.enableLight(0);
        assertAgreement(GL_LIGHT0, true, "GLSMLighting.enableLight");
        GLSMLighting.disableLight(0);
        assertAgreement(GL_LIGHT0, false, "GLSMLighting.disableLight");

        GLSMTextures.enableTexture();
        assertAgreement(GL_TEXTURE_2D, true, "GLSMTextures.enableTexture");
        GLSMTextures.disableTexture();
        assertAgreement(GL_TEXTURE_2D, false, "GLSMTextures.disableTexture");
    }

    @Test
    void displayListCompileKeepsMirrorsUntouchedAndReplayAppliesThem() {
        GLSMEnable.glDisable(GL_BLEND);
        GLSMEnable.glDisable(GL_DEPTH_TEST);
        GLSMEnable.glEnable(GL_ALPHA_TEST);

        DisplayListManager.glNewList(LIST_ID, GL_COMPILE);
        try {
            GLSMEnable.glEnable(GL_BLEND);
            GLSMEnable.glEnable(GL_DEPTH_TEST);
            GLSMEnable.glDisable(GL_ALPHA_TEST);
        } finally {
            DisplayListManager.glEndList();
        }
        assertAgreement(GL_BLEND, false, "COMPILE must not enable blend");
        assertAgreement(GL_DEPTH_TEST, false, "COMPILE must not enable depth test");
        assertAgreement(GL_ALPHA_TEST, true, "COMPILE must not disable alpha test");

        DisplayListManager.glCallList(LIST_ID);
        assertAgreement(GL_BLEND, true, "replay must enable blend everywhere");
        assertAgreement(GL_DEPTH_TEST, true, "replay must enable depth test everywhere");
        assertAgreement(GL_ALPHA_TEST, false, "replay must disable alpha test everywhere");
    }

    @Test
    void refusedLightIndexesLeaveMirrorsUntouched() {
        GLSMEnable.glDisable(GL_LIGHT0);
        assertAgreement(GL_LIGHT0, false, "premise");
        GLSMLighting.enableLight(-1);
        GLSMLighting.enableLight(8);
        GLSMLighting.disableLight(8);
        assertAgreement(GL_LIGHT0, false, "invalid light index must not mirror");
        assertFalse(GlsmEnableState.current().enabled(GL_LIGHT0 + 8),
                "invalid light index must not create a flat record");
    }

    private void assertAgreement(int cap, boolean expected, String label) {
        assertEquals(expected, GLSMEnable.glIsEnabled(cap), "GLSM query: " + label);
        assertEquals(expected, DirectGlCaptureEntry.sharedEnabled(cap), "raw query: " + label);
        assertEquals(expected, GlsmEnableState.current().enabled(cap), "flat record: " + label);
        switch (cap) {
            case GL_BLEND -> {
                assertEquals(expected, NativeRasterState.current().blendEnabled(), "raster blend: " + label);
                assertEquals(expected, RenderStateTable.current().blendEnabled(), "table blend: " + label);
                assertEquals(expected, Lane2StateMirror.current().register().key().blendEnabled(), "key blend: " + label);
            }
            case GL_DEPTH_TEST -> {
                assertEquals(expected, RenderStateTable.current().depthTestEnabled(), "table depth test: " + label);
                assertEquals(expected, Lane2StateMirror.current().register().key().depthTestEnabled(), "key depth test: " + label);
            }
            case GL_ALPHA_TEST -> assertEquals(expected, RenderStateTable.current().alphaTestEnabled(), "table alpha test: " + label);
            case GL_FOG -> {
                assertEquals(expected, ImmediateFogState.current().enabled(), "fog owner: " + label);
                assertEquals(expected, RenderStateTable.current().fogEnabled(), "table fog: " + label);
            }
            case GL_CULL_FACE -> {
                assertEquals(expected, NativeRasterState.current().cullEnabled(), "raster cull: " + label);
                assertEquals(expected, Lane2StateMirror.current().register().key().cullMode() != RenderStateKey.CULL_OFF,
                        "key cull: " + label);
            }
            case GL_SCISSOR_TEST -> assertEquals(expected, NativeRasterState.current().scissorTest(), "raster scissor: " + label);
            case GL_STENCIL_TEST -> {
                assertEquals(expected, NativeRasterState.current().stencilTestEnabled(), "raster stencil: " + label);
                assertEquals(expected, Lane2StateMirror.current().register().key().stencilTestEnabled(), "key stencil: " + label);
            }
            case GL_COLOR_LOGIC_OP -> {
                assertEquals(expected, NativeRasterState.current().logicOpEnabled(), "raster logic op: " + label);
                assertEquals(expected, Lane2StateMirror.current().register().key().logicOpEnabled(), "key logic op: " + label);
            }
            case GL_POLYGON_OFFSET_FILL -> assertEquals(expected, NativeRasterState.current().polygonOffsetFillEnabled(), "raster offset fill: " + label);
            case GL_POLYGON_OFFSET_LINE -> assertEquals(expected, NativeRasterState.current().polygonOffsetLineEnabled(), "raster offset line: " + label);
            case GL_POLYGON_OFFSET_POINT -> assertEquals(expected, NativeRasterState.current().polygonOffsetPointEnabled(), "raster offset point: " + label);
            case GL_LIGHTING -> assertEquals(expected, RenderStateTable.current().lightingEnabled(), "table lighting: " + label);
            case GL_LIGHT0 -> assertEquals(expected, RenderStateTable.current().lightEnabled(0), "table light0: " + label);
            case GL_TEXTURE_2D -> {
                int unit = RenderStateTable.current().activeTextureUnit();
                assertEquals(expected, RenderStateTable.current().texture2dEnabled(unit), "table texture2d: " + label);
                assertEquals(expected, NativeTextureBindings.current().enabled2d(unit), "native texture2d: " + label);
                if (unit == 0) {
                    assertEquals(expected, Lane2StateMirror.current().texture2dEnabled(), "mirror texture2d: " + label);
                }
            }
            default -> {
            }
        }
    }

    private static BooleanState glsmState(int cap) {
        return switch (cap) {
            case GL_BLEND -> GLStateManager.getBlendMode();
            case GL_DEPTH_TEST -> GLStateManager.getDepthTest();
            case GL_ALPHA_TEST -> GLStateManager.getAlphaTest();
            case GL_FOG -> GLStateManager.getFogMode();
            case GL_CULL_FACE -> GLStateManager.getCullState();
            case GL_SCISSOR_TEST -> GLStateManager.getScissorTest();
            case GL_STENCIL_TEST -> GLStateManager.getStencilTest();
            case GL_COLOR_LOGIC_OP -> GLStateManager.getColorLogicOpState();
            case GL_POLYGON_OFFSET_FILL -> GLStateManager.getPolygonOffsetFillState();
            case GL_POLYGON_OFFSET_LINE -> GLStateManager.getPolygonOffsetLineState();
            case GL_POLYGON_OFFSET_POINT -> GLStateManager.getPolygonOffsetPointState();
            case GL_LIGHTING -> GLStateManager.getLightingState();
            case GL_LIGHT0 -> GLStateManager.getLightStates()[0];
            case GL_TEXTURE_2D -> GLStateManager.getTextures().getTextureUnitStates(0);
            case GL_COLOR_MATERIAL -> GLStateManager.getColorMaterial();
            default -> throw new IllegalArgumentException("unmapped cap 0x" + Integer.toHexString(cap));
        };
    }
}
