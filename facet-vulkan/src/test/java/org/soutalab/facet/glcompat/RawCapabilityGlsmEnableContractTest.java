package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.state.RenderStateKey;
import org.soutalab.facet.glcompat.backend.DirectGlExecutor;
import org.soutalab.facet.glcompat.capture.DirectGlCaptureEntry;
import org.soutalab.facet.glcompat.hooks.GLSMConfig;
import org.soutalab.facet.glcompat.states.BooleanState;
import org.soutalab.facet.vulkan.GlsmEnableState;
import org.soutalab.facet.vulkan.ImmediateFogState;
import org.soutalab.facet.vulkan.NativeRasterState;
import org.soutalab.facet.vulkan.lane2.Lane2StateMirror;
import org.soutalab.facet.vulkan.lane2.RenderStateTable;

/**
 * Contract for the raw capability door updating the GLSM cached context stacks:
 * {@link DirectGlCaptureEntry#setCapability(int, boolean)} must keep
 * {@link GLSMEnable#glIsEnabled(int)} and {@link GLSMQueries#glGetBoolean(int)}
 * (their cached paths, not the backend bypass) in agreement with the raw
 * {@link DirectGlCaptureEntry#sharedEnabled(int)} record for every raw toggle.
 */
class RawCapabilityGlsmEnableContractTest {

    private static final int GL_DEPTH_TEST = 0x0B71;
    private static final int GL_BLEND = 0x0BE2;
    private static final int GL_CULL_FACE = 0x0B44;
    private static final int GL_FOG = 0x0B60;
    private static final int GL_SCISSOR_TEST = 0x0C11;
    private static final int GL_STENCIL_TEST = 0x0B90;
    private static final int GL_COLOR_LOGIC_OP = 0x0BF2;
    private static final int GL_LIGHT2 = 0x4002;
    private static final int GL_TEXTURE_1D = 0x0DE0;
    private static final int GL_CLIP_PLANE0 = 0x3000;

    private static final int[] CAPS = {
            GL_DEPTH_TEST, GL_BLEND, GL_CULL_FACE, GL_FOG, GL_SCISSOR_TEST,
            GL_STENCIL_TEST, GL_COLOR_LOGIC_OP, GL_LIGHT2, GL_TEXTURE_1D,
            GL_CLIP_PLANE0,
    };

    private final boolean[] savedStack = new boolean[CAPS.length];
    private final boolean[] savedFlat = new boolean[CAPS.length];
    private final boolean[] savedExecutor = new boolean[CAPS.length];
    private boolean savedRasterBlend;
    private boolean savedRasterCull;
    private boolean savedRasterStencil;
    private boolean savedRasterLogic;
    private boolean savedRasterScissor;
    private boolean savedFogOwner;
    private boolean savedTableBlend;
    private boolean savedTableDepth;
    private boolean savedTableFog;
    private boolean savedMirrorBlend;
    private boolean savedMirrorDepth;
    private int savedMirrorKey;
    private boolean savedClipPlane0;
    private int savedClipPlaneMask;
    private int savedClipPlaneGeneration;
    private Thread savedHolder;
    private boolean savedBypass;
    private boolean savedHudCacheOverride;
    private boolean savedHudCacheBlendEnabled;

    @BeforeEach
    void snapshotState() {
        savedHolder = GLStateManager.getDrawableGLHolder();
        savedBypass = GLStateManager.BYPASS_CACHE;
        savedHudCacheOverride = GLSMConfig.hudCacheOverride;
        savedHudCacheBlendEnabled = GLSMConfig.hudCacheBlendEnabled;
        GLStateManager.setDrawableGLHolder(Thread.currentThread());
        GLStateManager.BYPASS_CACHE = false;
        for (int i = 0; i < CAPS.length; i++) {
            savedStack[i] = capState(CAPS[i]).isEnabled();
            savedFlat[i] = GlsmEnableState.current().enabled(CAPS[i]);
            savedExecutor[i] = DirectGlExecutor.EXECUTOR.getBoolean(CAPS[i]);
        }

        NativeRasterState raster = NativeRasterState.current();
        savedRasterBlend = raster.blendEnabled();
        savedRasterCull = raster.cullEnabled();
        savedRasterStencil = raster.stencilTestEnabled();
        savedRasterLogic = raster.logicOpEnabled();
        savedRasterScissor = raster.scissorTest();
        savedFogOwner = ImmediateFogState.current().enabled();

        RenderStateTable table = RenderStateTable.current();
        savedTableBlend = table.blendEnabled();
        savedTableDepth = table.depthTestEnabled();
        savedTableFog = table.fogEnabled();

        Lane2StateMirror mirror = Lane2StateMirror.current();
        savedMirrorKey = mirror.register().key().value();
        savedMirrorBlend = mirror.blendEnabled();
        savedMirrorDepth = mirror.register().key().depthTestEnabled();

        GLContextState context = GLStateManager.ctx();
        savedClipPlane0 = context.clipPlaneStates[0].isEnabled();
        savedClipPlaneMask = context.clipPlaneEnabledMask;
        savedClipPlaneGeneration = context.clipPlaneGeneration;
        drainErrors();
    }

    @AfterEach
    void restoreStateAndDrainErrors() {
        for (int i = 0; i < CAPS.length; i++) {
            BooleanState state = capState(CAPS[i]);
            if (state.isEnabled() != savedStack[i]) {
                state.setEnabled(savedStack[i]);
            }
        }
        for (int i = 0; i < CAPS.length; i++) {
            GlsmEnableState.current().set(CAPS[i], savedFlat[i]);
            if (DirectGlExecutor.EXECUTOR.getBoolean(CAPS[i]) != savedExecutor[i]) {
                if (savedExecutor[i]) {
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
        ImmediateFogState.current().enabled(savedFogOwner);

        RenderStateTable table = RenderStateTable.current();
        table.setBlendEnabled(savedTableBlend);
        table.setDepthTestEnabled(savedTableDepth);
        table.setFogEnabled(savedTableFog);

        Lane2StateMirror mirror = Lane2StateMirror.current();
        mirror.setBlendEnabled(savedMirrorBlend);
        mirror.setDepthTestEnabled(savedMirrorDepth);
        mirror.register().setKey(new RenderStateKey(savedMirrorKey));

        GLContextState context = GLStateManager.ctx();
        context.clipPlaneStates[0].setEnabled(savedClipPlane0);
        context.clipPlaneEnabledMask = savedClipPlaneMask;
        context.clipPlaneGeneration = savedClipPlaneGeneration;

        GLStateManager.BYPASS_CACHE = savedBypass;
        GLSMConfig.hudCacheOverride = savedHudCacheOverride;
        GLSMConfig.hudCacheBlendEnabled = savedHudCacheBlendEnabled;
        GLStateManager.setDrawableGLHolder(savedHolder);
        drainErrors();
    }

    @Test
    void rawBlendToggleUpdatesHudCacheBlendFlag() {
        GLSMConfig.hudCacheOverride = true;
        GLSMConfig.hudCacheBlendEnabled = false;
        DirectGlCaptureEntry.setCapability(GL_BLEND, true);
        assertEquals(true, GLSMConfig.hudCacheBlendEnabled, "raw enable updates HUD blend flag");
        DirectGlCaptureEntry.setCapability(GL_BLEND, false);
        assertEquals(false, GLSMConfig.hudCacheBlendEnabled, "raw disable updates HUD blend flag");
    }

    @Test
    void rawCapabilityTogglesUpdateGlsmCachedQueries() {
        for (int cap : CAPS) {
            DirectGlCaptureEntry.setCapability(cap, false);
            assertAgreement(cap, false, "after raw disable 0x" + Integer.toHexString(cap));
            DirectGlCaptureEntry.setCapability(cap, true);
            assertAgreement(cap, true, "after raw enable 0x" + Integer.toHexString(cap));
            DirectGlCaptureEntry.setCapability(cap, false);
            assertAgreement(cap, false, "after second raw disable 0x" + Integer.toHexString(cap));
        }
    }

    private void assertAgreement(int cap, boolean expected, String label) {
        assertEquals(expected, capState(cap).isEnabled(), "GLSM cached stack: " + label);
        assertEquals(expected, GLSMEnable.glIsEnabled(cap), "GLSM glIsEnabled: " + label);
        assertEquals(expected, GLSMQueries.glGetBoolean(cap), "GLSM glGetBoolean: " + label);
        assertEquals(expected, DirectGlCaptureEntry.sharedEnabled(cap), "raw sharedEnabled: " + label);
    }

    private static BooleanState capState(int cap) {
        return switch (cap) {
            case GL_DEPTH_TEST -> GLStateManager.getDepthTest();
            case GL_BLEND -> GLStateManager.getBlendMode();
            case GL_CULL_FACE -> GLStateManager.getCullState();
            case GL_FOG -> GLStateManager.getFogMode();
            case GL_SCISSOR_TEST -> GLStateManager.getScissorTest();
            case GL_STENCIL_TEST -> GLStateManager.getStencilTest();
            case GL_COLOR_LOGIC_OP -> GLStateManager.getColorLogicOpState();
            case GL_LIGHT2 -> GLStateManager.getLightStates()[2];
            case GL_TEXTURE_1D -> GLStateManager.ctx().textures
                    .getTexture1DStates(GLStateManager.ctx().activeTextureUnit.getValue());
            case GL_CLIP_PLANE0 -> GLStateManager.ctx().clipPlaneStates[0];
            default -> throw new IllegalArgumentException("unmapped cap 0x" + Integer.toHexString(cap));
        };
    }

    private static void drainErrors() {
        for (int i = 0; i < 32; i++) {
            if (DirectGlExecutor.EXECUTOR.getError() == 0) {
                break;
            }
        }
    }
}
