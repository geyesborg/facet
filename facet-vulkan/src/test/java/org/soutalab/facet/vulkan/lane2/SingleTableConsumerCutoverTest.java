package org.soutalab.facet.vulkan.lane2;

import org.junit.jupiter.api.Test;

import org.soutalab.facet.vulkan.NativeRasterState;
import org.soutalab.facet.vulkan.NativeTextureBindings;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The consumer cutover that completes final-form Step 2: with {@code facet.state.singleTable}
 * on, the GlStateManager mixin writes only {@link RenderStateTable}, so the consumers that
 * used to read the legacy household - the state signature, the replay versions, the matrix
 * capture, the light payload - must read the table. The funnel ({@link Lane2ImmediateState})
 * is the seam they all read through, so these tests drive the funnel the way the recorder
 * and the replay paths do and assert the values land in, and answer from, the table.
 */
class SingleTableConsumerCutoverTest {

    /** A funnel wired to a fresh table, the production single-table shape. */
    private static Lane2ImmediateState delegatingFunnel(RenderStateTable table) {
        NativeRasterState raster = new NativeRasterState();
        return new Lane2ImmediateState(raster, new NativeTextureBindings(raster), table);
    }

    @Test
    void funnelWritesLandInTheTableAndReadBackFromIt() {
        RenderStateTable table = new RenderStateTable();
        table.setFlushOnChange(false);
        Lane2ImmediateState funnel = delegatingFunnel(table);

        funnel.blendEnabled(true);
        funnel.blendFunc(0x0302, 0x0303, 0x0302, 0x0303);
        funnel.blendEquation(0x800A, 0x800A);
        funnel.colorMask(0x7);
        funnel.depthTestEnabled(false);
        funnel.depthFunc(515);
        funnel.depthMask(false);
        funnel.alphaTestEnabled(true);
        funnel.alphaFunc(516, 0.5f);
        funnel.lightingEnabled(true);
        funnel.color(0.25f, 0.5f, 0.75f, 1.0f);

        assertTrue(table.blendEnabled());
        assertEquals(0x0302, table.blendSrcRgb());
        assertEquals(0x0303, table.blendDstAlpha());
        assertEquals(0x800A, table.blendEquationRgb());
        assertEquals(0x7, table.colorWriteMask());
        assertFalse(table.depthTestEnabled());
        assertEquals(515, table.depthFunc());
        assertFalse(table.depthWriteEnabled());
        assertTrue(table.alphaTestEnabled());
        assertEquals(516, table.alphaFunc());
        assertEquals(0.5f, table.alphaRef());
        assertTrue(table.lightingEnabled());
        assertEquals(0.25f, table.colorRed());
        assertEquals(0.75f, table.colorBlue());

        // And the funnel answers the same values back: a consumer cannot tell which
        // store is behind the seam.
        assertTrue(funnel.blendEnabled());
        assertTrue(funnel.blendMixes());
        assertEquals(515, funnel.depthFunc());
        assertEquals(516, funnel.alphaFunc());
        assertEquals(0.5f, funnel.alphaFuncReference());
        assertEquals(0x7, funnel.colorMask());
        assertEquals(0.25f, funnel.colorRed());
    }

    @Test
    void aNonDelegatingFunnelKeepsTheLegacyStores() {
        NativeRasterState raster = new NativeRasterState();
        Lane2ImmediateState funnel = new Lane2ImmediateState(raster, new NativeTextureBindings(raster));
        funnel.blendEnabled(true);
        funnel.depthFunc(515);
        // The legacy route is untouched by the cutover: blend still lands in the raster
        // ledger and the depth function in the funnel's own field.
        assertTrue(raster.blendEnabled());
        assertEquals(515, funnel.depthFunc());
    }

    @Test
    void funnelVersionsFollowTheTableGroups() {
        RenderStateTable table = new RenderStateTable();
        table.setFlushOnChange(false);
        Lane2ImmediateState funnel = delegatingFunnel(table);

        long key0 = funnel.keyStateVersion();
        long state0 = funnel.stateVersion();
        funnel.color(0.5f, 0.5f, 0.5f, 1.0f);
        assertEquals(key0, funnel.keyStateVersion(), "the colour is not signature-carried");
        assertNotEquals(state0, funnel.stateVersion());

        long state1 = funnel.stateVersion();
        funnel.lightEnabled(0, true);
        assertEquals(key0, funnel.keyStateVersion(), "the light mask is not signature-carried");
        assertNotEquals(state1, funnel.stateVersion());

        funnel.depthFunc(514);
        assertNotEquals(key0, funnel.keyStateVersion());
        funnel.blendFunc(1, 0, 1, 0);
        long keyAfterBlend = funnel.keyStateVersion();
        assertNotEquals(key0, keyAfterBlend, "blend factors are signature-carried");

        long projection0 = funnel.projectionVersion();
        long texture0 = funnel.textureMatrixVersion();
        funnel.matrixMode(Lane2ImmediateState.MATRIX_MODE_MODELVIEW);
        funnel.translate(1.0, 2.0, 3.0);
        assertEquals(projection0, funnel.projectionVersion(), "a modelview move refuses nothing");
        assertEquals(texture0, funnel.textureMatrixVersion());
        funnel.matrixMode(Lane2ImmediateState.MATRIX_MODE_PROJECTION);
        funnel.loadIdentity();
        assertNotEquals(projection0, funnel.projectionVersion());
        assertEquals(texture0, funnel.textureMatrixVersion());
        funnel.matrixMode(Lane2ImmediateState.MATRIX_MODE_TEXTURE);
        funnel.scale(2.0, 2.0, 2.0);
        assertNotEquals(texture0, funnel.textureMatrixVersion());

        long generation0 = funnel.lightGeneration();
        funnel.setLightDiffuse(0, 0.1f, 0.2f, 0.3f);
        assertNotEquals(generation0, funnel.lightGeneration());
    }

    @Test
    void tableVersionsMatchTheFunnelComposition() {
        RenderStateTable table = new RenderStateTable();
        table.setFlushOnChange(false);
        long key0 = table.keyStateVersion();
        long state0 = table.stateVersion();
        table.setColor(0.1f, 0.2f, 0.3f, 1.0f);
        assertEquals(key0, table.keyStateVersion());
        assertNotEquals(state0, table.stateVersion());
        table.setLightEnabled(1, true);
        assertEquals(key0, table.keyStateVersion());
        table.setAlphaFunc(516, 0.1f);
        assertNotEquals(key0, table.keyStateVersion());
        table.setBlendFuncSeparate(0x0302, 0x0303, 0x0302, 0x0303);
        assertNotEquals(key0, table.keyStateVersion(),
                "the table owns its blend factors, so its key version must move with them");
    }

    @Test
    void shadeModelTranslatesAtTheSeam() {
        RenderStateTable table = new RenderStateTable();
        table.setFlushOnChange(false);
        Lane2ImmediateState funnel = delegatingFunnel(table);
        funnel.shadeModel(Lane2ImmediateState.SHADE_FLAT);
        assertEquals(7424, table.shadeModel(), "the table keeps the GL enum");
        assertEquals(Lane2ImmediateState.SHADE_FLAT, funnel.shadeModel());
        funnel.shadeModel(Lane2ImmediateState.SHADE_SMOOTH);
        assertEquals(7425, table.shadeModel());
        assertEquals(Lane2ImmediateState.SHADE_SMOOTH, funnel.shadeModel());
    }

    @Test
    void alphaSpellingsShareOneReference() {
        RenderStateTable table = new RenderStateTable();
        table.setFlushOnChange(false);
        Lane2ImmediateState funnel = delegatingFunnel(table);
        funnel.alphaFunc(516, 0.5f);
        assertEquals(0.5f, funnel.alphaFuncReference(), "BH-03: alphaFunc writes both spellings");
        funnel.alphaFuncReference(0.25f);
        assertEquals(0.25f, funnel.alphaRef());
        assertEquals(0.25f, table.alphaRef());
        assertEquals(516, funnel.alphaFunc(), "the reference-only write keeps the function");
    }

    @Test
    void matrixPeeksDoNotAliasAcrossStacks() {
        RenderStateTable table = new RenderStateTable();
        table.setFlushOnChange(false);
        Lane2ImmediateState funnel = delegatingFunnel(table);
        float[] projection = new float[16];
        float[] modelview = new float[16];
        for (int i = 0; i < 16; i++) {
            projection[i] = 100.0f + i;
            modelview[i] = 200.0f + i;
        }
        funnel.setMatrix(Lane2ImmediateState.MATRIX_MODE_PROJECTION, projection);
        funnel.setMatrix(Lane2ImmediateState.MATRIX_MODE_MODELVIEW, modelview);
        float[] peekedProjection = funnel.peekMatrix(Lane2ImmediateState.MATRIX_MODE_PROJECTION);
        float[] peekedModelview = funnel.peekMatrix(Lane2ImmediateState.MATRIX_MODE_MODELVIEW);
        // Both peeks are held at once (the replay capture does exactly this), so the two
        // scratches must not alias.
        assertArrayEquals(projection, peekedProjection);
        assertArrayEquals(modelview, peekedModelview);
        assertArrayEquals(projection, funnel.matrix(Lane2ImmediateState.MATRIX_MODE_PROJECTION));
    }

    @Test
    void lightPositionsFoldTheTableModelview() {
        RenderStateTable table = new RenderStateTable();
        table.setFlushOnChange(false);
        Lane2ImmediateState funnel = delegatingFunnel(table);
        funnel.matrixMode(Lane2ImmediateState.MATRIX_MODE_MODELVIEW);
        funnel.loadIdentity();
        funnel.scale(2.0, 2.0, 2.0);
        funnel.setLightPosition(0, 1.0f, 0.0f, 0.0f);
        float[] directions = funnel.lightDirections();
        assertEquals(2.0f, directions[0], "the position folds the modelview in force at the call");
        assertEquals(2.0f, table.lightDirections()[0]);
    }

    @Test
    void pushPopRailsDoNotThrowUnderTheDelegation() {
        RenderStateTable table = new RenderStateTable();
        table.setFlushOnChange(false);
        Lane2ImmediateState funnel = delegatingFunnel(table);
        // The funnel's pop at the base is a silent no-op; the table's throws. The
        // delegation must keep the funnel's contract.
        funnel.popMatrix();
        assertEquals(1, table.modelviewDepth());
        for (int i = 0; i < 40; i++) {
            funnel.pushMatrix();
        }
        assertEquals(RenderStateTable.MAX_MATRIX_DEPTH, table.modelviewDepth(),
                "pushes past the fixed depth are skipped, not thrown");
        for (int i = 0; i < 40; i++) {
            funnel.popMatrix();
        }
        assertEquals(1, table.modelviewDepth());
    }

    @Test
    void bindsLandOnTheTablesActiveUnitAndInTheRegistry() {
        RenderStateTable table = new RenderStateTable();
        table.setFlushOnChange(false);
        NativeRasterState raster = new NativeRasterState();
        NativeTextureBindings bindings = new NativeTextureBindings(raster);
        Lane2ImmediateState funnel = new Lane2ImmediateState(raster, bindings, table);
        funnel.activeTextureUnit(3);
        funnel.bindTexture(77);
        assertEquals(77, table.boundTextureId(3));
        assertEquals(77, funnel.boundTextureName(3));
        assertEquals(77, bindings.texture2d(3),
                "the name registry keeps its contract in single-table mode");
        assertTrue(funnel.bindWouldChangeNothing(77));
        assertFalse(funnel.bindWouldChangeNothing(78));
        funnel.activeTextureUnit(0);
        assertEquals(0, funnel.boundTextureName());
    }

    @Test
    void funnelInitialAlphaPairMatchesTheTable() {
        // The parity gate's first-capture seat: before the game's first alphaFunc call the
        // funnel and the table must already agree, or every parity run opens with drift.
        Lane2ImmediateState funnel = new Lane2ImmediateState();
        RenderStateTable table = new RenderStateTable();
        assertEquals(table.alphaFunc(), funnel.alphaFunc());
        assertEquals(table.alphaRef(), funnel.alphaRef());
        assertEquals(table.alphaRef(), funnel.alphaFuncReference());
        assertEquals(519, funnel.alphaFunc(), "GL_ALWAYS, the game's own initial alpha function");
    }

    @Test
    void syncToHouseholdPublishesTheTableForTheConverterSeed() {
        RenderStateTable table = RenderStateTable.current();
        Lane2StateMirror mirror = Lane2StateMirror.current();
        NativeRasterState raster = NativeRasterState.current();
        try {
            table.setBlendEnabled(true);
            table.setBlendFuncSeparate(0x0302, 0x0303, 0x0302, 0x0303);
            table.setDepthFunc(515);
            table.setColor(0.2f, 0.4f, 0.6f, 0.8f);
            table.setActiveTextureUnit(2);
            table.bindTexture(99);
            float[] projection = new float[16];
            for (int i = 0; i < 16; i++) {
                projection[i] = 300.0f + i;
            }
            table.setProjectionMatrix(projection);

            table.syncToHousehold();

            assertTrue(mirror.register().key().blendEnabled());
            assertEquals(2, mirror.register().key().activeTextureUnit());
            assertEquals(99, mirror.register().boundTextureId());
            assertEquals(0x0302, raster.blendSrcRgb());
            assertEquals(0x0303, raster.blendDstRgb());
            assertEquals(515, mirror.depthFunc());
            assertEquals(0.2f, mirror.colorRed());
            float[] adopted = new float[16];
            mirror.projectionMatrix(adopted);
            assertArrayEquals(projection, adopted);
            assertEquals(99, NativeTextureBindings.current().texture2d(2));
        } finally {
            table.reset();
            mirror.reset();
            raster.cullEnabled(false);
            raster.cullFace(RenderStateTable.GL_BACK);
        }
    }
}
