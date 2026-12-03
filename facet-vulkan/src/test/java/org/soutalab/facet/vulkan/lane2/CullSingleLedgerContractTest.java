package org.soutalab.facet.vulkan.lane2;

import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.soutalab.facet.core.state.RenderStateKey;
import org.soutalab.facet.vulkan.NativeRasterState;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The C-4 single-ledger contract (NEON-SEAM-ESCALATION section 2, option B):
 * {@code NativeRasterState} is the only owner of the cull pair, {@link Lane2StateMirror}
 * is its projection into the register key, and every route that moves one side moves the
 * other in the same call. Before this ruling the mirror kept its own one-field
 * {@code cullMode}: a raw {@code glDisable(GL_CULL_FACE)} followed by a vanilla
 * {@code GlStateManager.enableCull()} (whose GL call the vanilla cache suppresses) left
 * the ledger disabled while the register claimed CULL_BACK for a whole frame, and a
 * {@code glCullFace} on the transformer's direct route never reached the register at all.
 */
class CullSingleLedgerContractTest {

    private Lane2StateMirror mirror;

    @BeforeEach
    void resetHousehold() {
        // Clear any flush hook a neighbouring test left on the shared ledger before the
        // reset below writes through it.
        NativeRasterState.current().beforeChange(null);
        this.mirror = Lane2StateMirror.current();
        this.mirror.reset();
    }

    @Test
    void mirrorCullWritesMoveTheLedgerTheFlushTheVersionAndTheKeyTogether() {
        NativeRasterState raster = NativeRasterState.current();
        AtomicInteger flushes = new AtomicInteger();
        raster.beforeChange(flushes::incrementAndGet);
        try {
            long versionBefore = raster.version();
            this.mirror.setCullEnabled(true);
            assertTrue(raster.cullEnabled());
            assertEquals(versionBefore + 1, raster.version());
            assertEquals(1, flushes.get(),
                    "the deferred-glyph flush runs under the old state, before the value moves");
            assertEquals(RenderStateKey.CULL_BACK, this.mirror.cullMode());
            assertEquals(RenderStateKey.CULL_BACK, this.mirror.register().key().cullMode());

            this.mirror.setCullFace(Lane2StateMirror.GL_FRONT);
            assertEquals(Lane2StateMirror.GL_FRONT, raster.cullFace());
            assertEquals(versionBefore + 2, raster.version());
            assertEquals(RenderStateKey.CULL_FRONT, this.mirror.register().key().cullMode());
        } finally {
            raster.beforeChange(null);
        }
    }

    @Test
    void theTransformerCullFaceRouteReachesTheRegisterKey() {
        NativeRasterState raster = NativeRasterState.current();
        // The raw capability door's ledger write (DirectGlCaptureEntry.setCapability,
        // GL_CULL_FACE) - the projection must carry it into the key on its own.
        raster.cullEnabled(true);
        assertEquals(RenderStateKey.CULL_BACK, this.mirror.register().key().cullMode());
        // The transformer's direct route: LWJGL glCullFace lands on this static and
        // nowhere else (the b70e4796d forwarding in the capture entry was unreachable
        // from it), so this call alone has to move the register.
        NativeRasterState.glCullFace(Lane2StateMirror.GL_FRONT);
        assertEquals(RenderStateKey.CULL_FRONT, this.mirror.cullMode());
        assertEquals(RenderStateKey.CULL_FRONT, this.mirror.register().key().cullMode());
    }

    @Test
    void aFaceSetWhileOffIsRememberedWithoutResurrectingCulling() {
        this.mirror.setCullFace(Lane2StateMirror.GL_FRONT);
        assertEquals(RenderStateKey.CULL_OFF, this.mirror.cullMode());
        assertEquals(RenderStateKey.CULL_OFF, this.mirror.register().key().cullMode());
        this.mirror.setCullEnabled(true);
        assertEquals(RenderStateKey.CULL_FRONT, this.mirror.register().key().cullMode());
    }

    @Test
    void resetAlignsTheLedgerAndTheKeyWithTheGlDefault() {
        this.mirror.setCullEnabled(true);
        this.mirror.setCullFace(Lane2StateMirror.GL_FRONT_AND_BACK);
        this.mirror.reset();
        NativeRasterState raster = NativeRasterState.current();
        assertFalse(raster.cullEnabled());
        assertEquals(Lane2StateMirror.GL_BACK, raster.cullFace());
        assertEquals(RenderStateKey.DEFAULT, this.mirror.register().key());
    }

    @Test
    void nativeRasterColorMaskAndBlendFuncReachDirectGlStateTracker() {
        var exec = org.soutalab.facet.glcompat.backend.DirectGlExecutor.EXECUTOR;
        var probe = new org.soutalab.facet.core.state.LightStateRegister();
        try {
            NativeRasterState.glColorMask(false, false, false, false);
            assertEquals(0, NativeRasterState.current().colorMask());
            exec.syncToRegister(probe);
            assertEquals(0, probe.key().colorWriteMask(),
                    "NativeRasterState.glColorMask(false,...) must reach DirectGlStateTracker so stencil-only passes do not write colour");

            NativeRasterState.glColorMask(true, true, true, true);
            assertEquals(0xF, NativeRasterState.current().colorMask());
            exec.syncToRegister(probe);
            assertEquals(0xF, probe.key().colorWriteMask());

            NativeRasterState.glBlendFuncSeparate(0x0302, 0x0303, 1, 0);
            assertEquals(0x0302, NativeRasterState.current().blendSrcRgb());
            assertEquals(0x0303, NativeRasterState.current().blendDstRgb());
            assertEquals(0x0302, exec.getInteger(0x80C9)); // GL_BLEND_SRC_RGB
            assertEquals(0x0303, exec.getInteger(0x80C8)); // GL_BLEND_DST_RGB
        } finally {
            NativeRasterState.glColorMask(true, true, true, true);
            NativeRasterState.glBlendFuncSeparate(1, 0, 1, 0);
        }
    }
}
