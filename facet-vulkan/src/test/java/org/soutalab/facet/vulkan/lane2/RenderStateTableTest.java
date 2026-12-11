package org.soutalab.facet.vulkan.lane2;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.soutalab.facet.core.state.RenderStateKey;
import org.soutalab.facet.vulkan.NativeRasterState;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The single table's own contract (final-form Step 2): GL's defaults on a fresh table (SM-3),
 * a dirty mask that moves only when a value does, fixed-length matrix stacks with the register's
 * bounds, per-unit texture stacks with one owner (SM-1), the modelview fold at
 * {@code glLight(GL_POSITION)}, and a reset that returns every group to its default.
 */
class RenderStateTableTest {

    private RenderStateTable table;

    @BeforeEach
    void freshTable() {
        NativeRasterState raster = NativeRasterState.current();
        raster.beforeChange(null);
        // The cull pair lives in the shared ledger (C-4), so the table's key projection and
        // hash read it: pin it to the GL default (off, BACK) for every test in this class.
        raster.cullEnabled(false);
        raster.cullFace(RenderStateTable.GL_BACK);
        this.table = new RenderStateTable();
        this.table.setFlushOnChange(false);
    }

    @Test
    void aFreshTableHoldsTheGlDefaults() {
        assertFalse(this.table.blendEnabled());
        assertEquals(RenderStateTable.GL_ONE, this.table.blendSrcRgb());
        assertEquals(RenderStateTable.GL_ZERO, this.table.blendDstRgb());
        assertEquals(RenderStateTable.GL_ONE, this.table.blendSrcAlpha());
        assertEquals(RenderStateTable.GL_ZERO, this.table.blendDstAlpha());
        assertEquals(RenderStateTable.GL_FUNC_ADD, this.table.blendEquationRgb());
        assertEquals(RenderStateTable.GL_FUNC_ADD, this.table.blendEquationAlpha());
        assertTrue(this.table.depthTestEnabled());
        assertTrue(this.table.depthWriteEnabled());
        assertEquals(513, this.table.depthFunc(), "GL_LESS is the initial depth function (SM-3)");
        assertFalse(this.table.alphaTestEnabled());
        assertEquals(519, this.table.alphaFunc(), "GL_ALWAYS is the initial alpha function (SM-3)");
        assertEquals(0.0f, this.table.alphaRef());
        assertEquals(0xF, this.table.colorWriteMask());
        assertEquals(1.0f, this.table.colorRed());
        assertEquals(1.0f, this.table.colorAlpha());
        assertTrue(this.table.texture2dEnabled());
        assertEquals(0, this.table.activeTextureUnit());
        assertEquals(0, this.table.boundTextureId());
        assertEquals(7425, this.table.shadeModel(), "GL_SMOOTH");
        assertFalse(this.table.lightingEnabled());
        assertEquals(0, this.table.lightsEnabledMask());
        assertArrayEquals(new float[]{0, 0, 1, 0, 0, 1}, this.table.lightDirections(), 0.0f);
        assertArrayEquals(new float[]{1, 1, 1, 0, 0, 0}, this.table.lightDiffuse(), 0.0f);
        assertArrayEquals(new float[]{0.2f, 0.2f, 0.2f}, this.table.lightAmbient(), 0.0f);
        assertFalse(this.table.fogEnabled());
        assertEquals(2048, this.table.fogGlMode(), "GL_EXP");
        assertEquals(1.0f, this.table.fogDensity());
        assertEquals(0.0f, this.table.fogStart());
        assertEquals(1.0f, this.table.fogEnd());
        assertEquals(1.0f, this.table.fogAlpha());
        assertFalse(this.table.fogRadialRequested());
        assertEquals(RenderStateTable.GL_MODELVIEW, this.table.matrixMode());
        assertEquals(1, this.table.modelviewDepth());
        assertEquals(1, this.table.projectionDepth());
        float[] top = new float[16];
        this.table.modelviewMatrix(top);
        assertArrayEquals(identity(), top, 0.0f);
        assertEquals(0L, this.table.dirtyMask(), "a fresh table has nothing to republish");
    }

    @Test
    void theDirtyMaskMovesOnlyWhenAValueDoes() {
        this.table.setBlendEnabled(true);
        assertEquals(RenderStateTable.DIRTY_BLEND | RenderStateTable.DIRTY_KEY,
                this.table.consumeDirtyMask());
        assertEquals(0L, this.table.dirtyMask(), "consume clears the mask");
        this.table.setBlendEnabled(true);
        assertEquals(0L, this.table.dirtyMask(), "a redundant write is not a change");
        this.table.setDepthFunc(514);
        assertEquals(RenderStateTable.DIRTY_DEPTH, this.table.consumeDirtyMask(),
                "the depth function is not key-carried, so no DIRTY_KEY");
        this.table.setColorMask(0x5);
        assertEquals(RenderStateTable.DIRTY_COLOR | RenderStateTable.DIRTY_KEY,
                this.table.consumeDirtyMask());
    }

    @Test
    void theKeyProjectionCarriesOnlyTheTableOwnedFields() {
        this.table.setBlendEnabled(true);
        this.table.setDepthWriteEnabled(false);
        this.table.setColorMask(0x3);
        this.table.setActiveTextureUnit(2);
        RenderStateKey expected = RenderStateKey.builder()
                .blendEnabled(true)
                .depthTestEnabled(true)
                .depthWriteEnabled(false)
                .cullMode(RenderStateKey.CULL_OFF)
                .colorWriteMask(0x3)
                .activeTextureUnit(2)
                .build();
        assertEquals(expected, this.table.key());
    }

    @Test
    void cullWritesLandInTheSingleLedgerNotACopy() {
        NativeRasterState raster = NativeRasterState.current();
        boolean enabledBefore = raster.cullEnabled();
        int faceBefore = raster.cullFace();
        try {
            this.table.setCullEnabled(true);
            assertTrue(raster.cullEnabled(), "the table's cull write is the ledger's value (C-4)");
            assertEquals(RenderStateKey.CULL_BACK, this.table.cullMode());
            this.table.setCullFace(RenderStateTable.GL_FRONT);
            assertEquals(RenderStateTable.GL_FRONT, raster.cullFace());
            assertEquals(RenderStateKey.CULL_FRONT, this.table.key().cullMode());
            assertThrows(IllegalArgumentException.class,
                    () -> this.table.setCullFace(1031), "GL_CULL_FACE accepts faces only");
        } finally {
            raster.cullEnabled(enabledBefore);
            raster.cullFace(faceBefore);
        }
    }

    @Test
    void colorMaskWritesThroughToTheRasterLedgerTheClearSeatsRead() {
        NativeRasterState raster = NativeRasterState.current();
        int before = raster.colorMask();
        try {
            raster.colorMask(0xF);
            // VoxelMap's destination-alpha mask pass sets (F,F,F,T) through
            // GlStateManager, which in single-table mode writes only this table
            // and cancels its body; the clear seats read the raster ledger, so
            // the alpha-only mask must be there before the glClear that follows.
            this.table.setColorMask(false, false, false, true);
            assertEquals(0x8, raster.colorMask(),
                    "an alpha-only mask reaches the ledger the clear seats read");
            this.table.setColorMask(0xF);
            assertEquals(0xF, raster.colorMask());
            // A redundant table write still repairs a ledger another route moved.
            raster.colorMask(0x8);
            this.table.setColorMask(0xF);
            assertEquals(0xF, raster.colorMask());
        } finally {
            raster.colorMask(before);
        }
    }

    @Test
    void matrixStacksPushPopAndComposeLikeTheRegister() {
        float[] top = new float[16];
        this.table.translate(1.0f, 2.0f, 3.0f);
        this.table.pushMatrix();
        assertEquals(2, this.table.modelviewDepth());
        this.table.translate(10.0f, 0.0f, 0.0f);
        this.table.currentMatrix(top);
        assertEquals(11.0f, top[12], 0.0f);
        assertEquals(2.0f, top[13], 0.0f);
        this.table.popMatrix();
        assertEquals(1, this.table.modelviewDepth());
        this.table.currentMatrix(top);
        assertEquals(1.0f, top[12], 0.0f);
        assertThrows(IllegalStateException.class, () -> this.table.popMatrix(),
                "the base matrix cannot be popped");
        for (int i = 1; i < RenderStateTable.MAX_MATRIX_DEPTH; i++) {
            this.table.pushMatrix();
        }
        assertThrows(IllegalStateException.class, () -> this.table.pushMatrix(),
                "the stack is bounded at the register's depth");
    }

    @Test
    void multMatrixPostMultipliesAndRotateTurnsTheTop() {
        float[] scale2 = identity();
        scale2[0] = 2.0f;
        scale2[5] = 2.0f;
        scale2[10] = 2.0f;
        this.table.multMatrix(scale2);
        float[] top = new float[16];
        this.table.currentMatrix(top);
        assertEquals(2.0f, top[0], 0.0f);
        this.table.loadIdentity();
        this.table.rotate(90.0f, 0.0f, 0.0f, 1.0f);
        this.table.currentMatrix(top);
        // A +90-degree turn about z takes the x column to +y.
        assertEquals(0.0f, top[0], 1.0e-6f);
        assertEquals(1.0f, top[1], 1.0e-6f);
        assertEquals(-1.0f, top[4], 1.0e-6f);
        assertEquals(0.0f, top[5], 1.0e-6f);
    }

    @Test
    void orthoReplacesTheActiveTop() {
        this.table.setMatrixMode(RenderStateTable.GL_PROJECTION);
        this.table.ortho(0.0, 800.0, 600.0, 0.0, 0.1, 1000.0);
        float[] top = new float[16];
        this.table.currentMatrix(top);
        assertEquals(2.0f / 800.0f, top[0], 1.0e-7f);
        assertEquals(-2.0f / 600.0f, top[5], 1.0e-7f);
        assertEquals(-1.0f, top[12], 1.0e-6f);
        assertEquals(1.0f, top[13], 1.0e-6f);
        assertEquals(1, this.table.projectionDepth());
        float[] modelview = new float[16];
        this.table.modelviewMatrix(modelview);
        assertArrayEquals(identity(), modelview, 0.0f, "ortho addressed the projection stack only");
    }

    @Test
    void everyMatrixWriteMovesTheMatrixVersion() {
        // Issue #955: under the single-table cutover these writes are the only
        // witness the recorder's captured matrices are stale, so each one must
        // move the version - a write that does not freezes the captured pair at
        // the previous batch's transform (the panorama's six faces all baked
        // with face 0's modelview).
        long version = this.table.matrixVersion();
        this.table.rotate(90.0f, 0.0f, 1.0f, 0.0f);
        assertTrue(this.table.matrixVersion() > version, "rotate moves the version");
        version = this.table.matrixVersion();
        this.table.pushMatrix();
        assertTrue(this.table.matrixVersion() > version, "push moves the version");
        version = this.table.matrixVersion();
        this.table.popMatrix();
        assertTrue(this.table.matrixVersion() > version, "pop moves the version");
        version = this.table.matrixVersion();
        this.table.loadIdentity();
        assertTrue(this.table.matrixVersion() > version, "loadIdentity moves the version");
        version = this.table.matrixVersion();
        this.table.translate(1.0f, 0.0f, 0.0f);
        assertTrue(this.table.matrixVersion() > version, "translate moves the version");
        version = this.table.matrixVersion();
        this.table.scale(2.0f, 2.0f, 2.0f);
        assertTrue(this.table.matrixVersion() > version, "scale moves the version");
        version = this.table.matrixVersion();
        this.table.multMatrix(identity());
        assertTrue(this.table.matrixVersion() > version, "multMatrix moves the version");
        version = this.table.matrixVersion();
        this.table.setMatrixMode(RenderStateTable.GL_PROJECTION);
        this.table.ortho(0.0, 800.0, 600.0, 0.0, 0.1, 1000.0);
        assertTrue(this.table.matrixVersion() > version, "ortho moves the version");
        version = this.table.matrixVersion();
        this.table.setBlendEnabled(true);
        assertEquals(version, this.table.matrixVersion(),
                "a non-matrix write leaves the version alone");
    }

    @Test
    void textureStacksArePerUnitWithOneOwner() {
        this.table.setMatrixMode(RenderStateTable.GL_TEXTURE);
        this.table.setActiveTextureUnit(1);
        this.table.translate(5.0f, 0.0f, 0.0f);
        float[] unit1 = new float[16];
        float[] unit0 = new float[16];
        this.table.textureMatrix(1, unit1);
        this.table.textureMatrix(0, unit0);
        assertEquals(5.0f, unit1[12], 0.0f, "the write landed on unit 1's stack (SM-1)");
        assertArrayEquals(identity(), unit0, 0.0f, "unit 0's stack is a separate owner");
        this.table.pushMatrix();
        assertEquals(2, this.table.textureDepth(1));
        assertEquals(1, this.table.textureDepth(0));
    }

    @Test
    void lightPositionFoldsTheModelviewInForce() {
        this.table.rotate(90.0f, 0.0f, 0.0f, 1.0f);
        this.table.setLightPosition(0, 1.0f, 0.0f, 0.0f);
        float[] directions = this.table.lightDirections();
        assertEquals(0.0f, directions[0], 1.0e-6f);
        assertEquals(1.0f, directions[1], 1.0e-6f);
        assertEquals(0.0f, directions[2], 1.0e-6f);
        long generation = this.table.lightGeneration();
        this.table.setLightPosition(0, 1.0f, 0.0f, 0.0f);
        assertEquals(generation, this.table.lightGeneration(),
                "re-folding to the same direction is not a change");
    }

    @Test
    void restoreLightStateReportsWhetherAnythingMoved() {
        float[] directions = {0, 0, 1, 0, 0, 1};
        float[] diffuse = {1, 1, 1, 0, 0, 0};
        float[] ambient = {0.2f, 0.2f, 0.2f};
        assertFalse(this.table.restoreLightState(directions, diffuse, ambient, 7425),
                "restoring the defaults over the defaults moves nothing");
        diffuse[0] = 0.5f;
        assertTrue(this.table.restoreLightState(directions, diffuse, ambient, 7425));
        assertEquals(0.5f, this.table.lightDiffuse()[0], 0.0f);
    }

    @Test
    void resetReturnsEveryGroupToTheGlDefaults() {
        this.table.setBlendEnabled(true);
        this.table.setBlendFuncSeparate(770, 771, 1, 0);
        this.table.setDepthFunc(515);
        this.table.setAlphaFunc(516, 0.5f);
        this.table.setColorMask(0x1);
        this.table.setColor(0.1f, 0.2f, 0.3f, 0.4f);
        this.table.setActiveTextureUnit(3);
        this.table.bindTexture(42);
        this.table.setShadeModel(7424);
        this.table.setLightingEnabled(true);
        this.table.setFogEnabled(true);
        this.table.setFogParameter(0x0B62, 0.25f);
        this.table.translate(9.0f, 9.0f, 9.0f);
        this.table.reset();
        assertFalse(this.table.blendEnabled());
        assertEquals(RenderStateTable.GL_ONE, this.table.blendSrcRgb());
        assertEquals(513, this.table.depthFunc());
        assertEquals(519, this.table.alphaFunc());
        assertEquals(0.0f, this.table.alphaRef());
        assertEquals(0xF, this.table.colorWriteMask());
        assertEquals(0, this.table.activeTextureUnit());
        assertEquals(0, this.table.boundTextureId());
        assertEquals(7425, this.table.shadeModel());
        assertFalse(this.table.lightingEnabled());
        assertFalse(this.table.fogEnabled());
        assertEquals(1.0f, this.table.fogDensity());
        float[] top = new float[16];
        this.table.modelviewMatrix(top);
        assertArrayEquals(identity(), top, 0.0f);
        assertEquals(0L, this.table.dirtyMask());
        assertEquals(new RenderStateTable().stateHash(), this.table.stateHash(),
                "a reset table is indistinguishable from a fresh one");
    }

    private static float[] identity() {
        float[] m = new float[16];
        m[0] = 1.0f;
        m[5] = 1.0f;
        m[10] = 1.0f;
        m[15] = 1.0f;
        return m;
    }
}
