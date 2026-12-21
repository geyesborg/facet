package org.soutalab.facet.glcompat.recording;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.state.LightStateRegister;
import org.soutalab.facet.glcompat.DirectGlDispatcher;
import org.soutalab.facet.glcompat.DisplayListManager;
import org.soutalab.facet.glcompat.GLContextState;
import org.soutalab.facet.glcompat.GLSMRasterizer;
import org.soutalab.facet.glcompat.GLStateManager;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Display-list behavior for the eight GLSMRasterizer state setters wired by
 * q-facet-v040-2436. Before the wiring, each of these threw
 * {@code UnsupportedOperationException} when a display list was recording, so
 * any mod compiling one into a list crashed at compile time. The contract:
 * inside {@code GL_COMPILE} the calls are recorded and live state is left
 * untouched; at {@code glCallList} the recorded values land in live state.
 */
class RasterizerStateDisplayListTest {

    private static final int GL_COMPILE = 0x1300;

    // Id no other test in this module compiles, so the shared static cache cannot collide.
    private static final int LIST_ID = 780211;

    private LightStateRegister register;

    @BeforeEach
    void attach() {
        this.register = new LightStateRegister();
        DirectGlDispatcher.attachRegister(this.register);
    }

    @AfterEach
    void detach() {
        DisplayListManager.glDeleteLists(LIST_ID, 1);
        DisplayListManager.abortIfLeaked();
        DirectGlDispatcher.attachRegister(null);
        this.register.close();
    }

    @Test
    void rasterizerStateIsCompiledNotExecutedAndAppliesOnCall() {
        GLContextState ctx = GLStateManager.ctx();
        float clampBefore = ctx.polygonState.getOffsetClamp();
        float coverageBefore = ctx.sampleCoverageValue;
        int patchVerticesBefore = ctx.patchVertices;
        float[] outerBefore = ctx.patchDefaultOuterLevel.clone();
        float minShadingBefore = ctx.minSampleShadingValue;
        float[] boxBefore = ctx.primitiveBoundingBox.clone();
        int provokingBefore = ctx.provokingVertexMode;
        int clampReadBefore = ctx.clampReadColor;

        DisplayListManager.glNewList(LIST_ID, GL_COMPILE);
        assertDoesNotThrow(() -> {
            GLSMRasterizer.glPolygonOffsetClamp(1.5f, -2.0f, 0.25f);
            GLSMRasterizer.glSampleCoverage(0.5f, true);
            GLSMRasterizer.glPatchParameteri(0x8E72, 7);
            GLSMRasterizer.glPatchParameterfv(0x8E74, new float[]{0.1f, 0.2f, 0.3f, 0.4f});
            GLSMRasterizer.glMinSampleShading(0.75f);
            GLSMRasterizer.glPrimitiveBoundingBox(-0.5f, -0.25f, 0.0f, 0.5f, 1.5f, 1.25f, 2.0f, 2.5f);
            GLSMRasterizer.glProvokingVertex(0x8E4D);
            GLSMRasterizer.glClampColor(0x891C, 1);
        }, "recording these state setters into a display list must not throw");
        DisplayListManager.glEndList();

        assertEquals(clampBefore, ctx.polygonState.getOffsetClamp(), "compile must not execute glPolygonOffsetClamp");
        assertEquals(coverageBefore, ctx.sampleCoverageValue, "compile must not execute glSampleCoverage");
        assertEquals(patchVerticesBefore, ctx.patchVertices, "compile must not execute glPatchParameteri");
        assertArrayEquals(outerBefore, ctx.patchDefaultOuterLevel, "compile must not execute glPatchParameterfv");
        assertEquals(minShadingBefore, ctx.minSampleShadingValue, "compile must not execute glMinSampleShading");
        assertArrayEquals(boxBefore, ctx.primitiveBoundingBox, "compile must not execute glPrimitiveBoundingBox");
        assertEquals(provokingBefore, ctx.provokingVertexMode, "compile must not execute glProvokingVertex");
        assertEquals(clampReadBefore, ctx.clampReadColor, "compile must not execute glClampColor");

        DisplayListManager.glCallList(LIST_ID);

        assertEquals(0.25f, ctx.polygonState.getOffsetClamp());
        assertEquals(0.5f, ctx.sampleCoverageValue);
        assertEquals(7, ctx.patchVertices);
        assertArrayEquals(new float[]{0.1f, 0.2f, 0.3f, 0.4f}, ctx.patchDefaultOuterLevel);
        assertEquals(0.75f, ctx.minSampleShadingValue);
        assertArrayEquals(new float[]{-0.5f, -0.25f, 0.0f, 0.5f, 1.5f, 1.25f, 2.0f, 2.5f}, ctx.primitiveBoundingBox);
        assertEquals(0x8E4D, ctx.provokingVertexMode);
        assertEquals(1, ctx.clampReadColor);
    }
}
