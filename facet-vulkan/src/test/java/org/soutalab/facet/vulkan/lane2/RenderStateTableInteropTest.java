package org.soutalab.facet.vulkan.lane2;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.soutalab.facet.core.state.LightStateRegister;
import org.soutalab.facet.glcompat.backend.DirectGlExecutor;
import org.soutalab.facet.vulkan.ImmediateFogState;
import org.soutalab.facet.vulkan.NativeRasterState;
import org.soutalab.facet.vulkan.NativeTextureBindings;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * The Step 2 interop contract: the GlStateManager route and the raw-GL route, executed
 * alternately against the household the single {@link RenderStateTable} now shares, must agree
 * on every read either route can make - the converter's {@code glGet*} answers at the Lane 3
 * boundary, the matrix stacks, the per-unit texture stacks (SM-1), and the before-change glyph
 * flush order (SM-2). The parity audit's own dual-write contract has its own home in
 * {@link RenderStateTableDualWriteParityTest}, which runs in a JVM pinned to the parity
 * configuration: the contract presupposes two stores, and the cutover leaves one.
 */
class RenderStateTableInteropTest {

    /** The register key's converter-owned bits (stencil / scissor / logic-op / polygon), which the table's projection leaves at their defaults. */
    private static final int CONVERTER_OWNED_BITS = 0x338;

    private Lane2StateMirror mirror;
    private RenderStateTable table;
    private DirectGlExecutor exec;

    @BeforeEach
    void resetHousehold() {
        NativeRasterState raster = NativeRasterState.current();
        raster.beforeChange(null);
        this.mirror = Lane2StateMirror.current();
        this.mirror.reset();
        // The raster ledger's extended groups, back to GL's defaults (the Cull contract's
        // restore pattern: the statics are the raw route's landing points).
        NativeRasterState.glBlendFuncSeparate(1, 0, 1, 0);
        NativeRasterState.glBlendEquationSeparate(
                RenderStateTable.GL_FUNC_ADD, RenderStateTable.GL_FUNC_ADD);
        NativeRasterState.glColorMask(true, true, true, true);
        Lane2ImmediateState immediate = this.mirror.immediate();
        immediate.alphaTestEnabled(false);
        immediate.lightingEnabled(false);
        immediate.lightEnabled(0, false);
        immediate.lightEnabled(1, false);
        immediate.shadeModel(Lane2ImmediateState.SHADE_SMOOTH);
        ImmediateFogState fog = ImmediateFogState.current();
        fog.enabled(false);
        fog.parameter(0x0B65, 2048);
        fog.parameter(0x0B62, 1.0f);
        fog.parameter(0x0B63, 0.0f);
        fog.parameter(0x0B64, 1.0f);
        fog.color(0.0f, 0.0f, 0.0f);
        this.table = RenderStateTable.current();
        this.table.reset();
        this.table.setFlushOnChange(true);
        this.exec = DirectGlExecutor.EXECUTOR;
        StateParityAudit.reset();
    }

    /**
     * The immediate state's matrix stacks are the production singleton's own deques,
     * which no reset in the household restores: a test here that translates or pushes
     * a stack would otherwise hand the residue to whichever test runs next in the
     * JVM (MatrixModeOwnershipTest's pristine-stack premise is the standing victim).
     * Pop every stack back to its base and identity it, whatever the test left.
     */
    @AfterEach
    void restoreImmediateMatrixStacks() {
        Lane2ImmediateState immediate = this.mirror.immediate();
        // The texture stacks are per-unit: identity both units the household uses.
        for (int unit : new int[]{0, 1}) {
            immediate.activeTextureUnit(unit);
            immediate.matrixModeGl(RenderStateTable.GL_TEXTURE);
            for (int i = 0; i < 64; i++) {
                immediate.popMatrix();
            }
            immediate.loadIdentity();
        }
        immediate.activeTextureUnit(0);
        for (int glMode : new int[]{RenderStateTable.GL_PROJECTION,
                RenderStateTable.GL_MODELVIEW}) {
            immediate.matrixModeGl(glMode);
            for (int i = 0; i < 64; i++) {
                immediate.popMatrix();
            }
            immediate.loadIdentity();
        }
        immediate.matrixModeGl(RenderStateTable.GL_MODELVIEW);
    }

    @Test
    void alternatingRoutesAgreeOnTheConvertersGlGetAnswers() {
        // The GlStateManager route: the mixin's landing points on the mirror, with the table
        // written alongside, exactly as the parity mode writes it.
        this.mirror.setBlendEnabled(true);
        this.table.setBlendEnabled(true);
        this.mirror.setDepthTestEnabled(false);
        this.table.setDepthTestEnabled(false);
        this.mirror.setColorMask(false, true, false, true);
        this.table.setColorMask(false, true, false, true);
        this.mirror.setActiveTextureUnit(2);
        this.table.setActiveTextureUnit(2);
        this.mirror.setCullEnabled(true);
        this.mirror.setCullFace(Lane2StateMirror.GL_FRONT);
        this.table.setCullEnabled(true);
        this.table.setCullFace(RenderStateTable.GL_FRONT);

        // The excursion seed carries the GSM route's key into the converter, whose glGet*
        // answers are the raw route's read of that same state.
        this.exec.syncFromRegister(this.mirror.register());
        assertEquals(0x0404, this.exec.getInteger(0x0B45),
                "GL_CULL_FACE_MODE answers GL_FRONT after the GSM route set it");
        assertEquals(this.table.key().value(),
                this.mirror.register().key().value() & ~CONVERTER_OWNED_BITS,
                "the table's key projection and the register's agree on the table-owned fields");

        // The raw-GL route: blend factors land on the raster ledger's statics, and the
        // excursion exit publishes them where a glGet* reads them.
        NativeRasterState.glBlendFuncSeparate(0x0306, 0x0307, 0, 1);
        LightStateRegister probe = new LightStateRegister();
        this.exec.syncToRegister(probe);
        assertEquals(0x0306, this.exec.getInteger(0x80C9), "GL_BLEND_SRC_RGB");
        assertEquals(0x0307, this.exec.getInteger(0x80C8), "GL_BLEND_DST_RGB");
        assertEquals(0, this.exec.getInteger(0x80CB), "GL_BLEND_SRC_ALPHA");
        assertEquals(1, this.exec.getInteger(0x80CA), "GL_BLEND_DST_ALPHA");

        // The dispatcher's exit adoption: the table takes the published outcome, so the next
        // GSM-route read and the raw route's write are the same values in one store.
        this.table.syncFromHousehold();
        assertEquals(0x0306, this.table.blendSrcRgb());
        assertEquals(0x0307, this.table.blendDstRgb());
        assertEquals(0, this.table.blendSrcAlpha());
        assertEquals(1, this.table.blendDstAlpha());
        assertEquals(this.table.key().value(), probe.key().value() & ~CONVERTER_OWNED_BITS,
                "after the exit adoption the table and the published register key still agree");
    }

    @Test
    void matrixStacksStayAlignedAcrossTheTwoRoutes() {
        float[] fromRegister = new float[16];
        float[] fromTable = new float[16];
        this.mirror.setMatrixMode(Lane2StateMirror.GL_MODELVIEW);
        this.table.setMatrixMode(RenderStateTable.GL_MODELVIEW);
        this.mirror.pushMatrix();
        this.table.pushMatrix();
        this.mirror.translate(3.0f, 4.0f, 5.0f);
        this.table.translate(3.0f, 4.0f, 5.0f);
        this.mirror.register().currentMatrix(fromRegister);
        this.table.modelviewMatrix(fromTable);
        assertArrayEquals(fromRegister, fromTable, 0.0f,
                "the same GSM op sequence composes the same modelview top in both stores");
        assertEquals(this.mirror.register().matrixDepth(), this.table.modelviewDepth());
        this.mirror.popMatrix();
        this.table.popMatrix();

        // The texture stacks: unit 1's stack is written on both routes, unit 0's on neither.
        // The unit is selected through the funnel, the one seat both modes route by: the
        // legacy funnel keeps its own per-unit stacks, aimed by the bindings ledger's unit,
        // while under the single-table cutover the funnel delegates, so its selection sets
        // the table's unit and its writes land on the table's stack for that unit. The
        // table route then writes the same unit directly, as before.
        Lane2ImmediateState immediate = this.mirror.immediate();
        int unitBefore = immediate.activeTextureUnit();
        try {
            immediate.activeTextureUnit(1);
            immediate.matrixModeGl(RenderStateTable.GL_TEXTURE);
            immediate.translate(7.0, 0.0, 0.0);
            this.table.setActiveTextureUnit(1);
            this.table.setMatrixMode(RenderStateTable.GL_TEXTURE);
            this.table.translate(7.0f, 0.0f, 0.0f);
            float[] tableUnit1 = new float[16];
            float[] tableUnit0 = new float[16];
            this.table.textureMatrix(1, tableUnit1);
            this.table.textureMatrix(0, tableUnit0);
            assertArrayEquals(immediate.textureMatrix(1), tableUnit1, 0.0f,
                    "unit 1's texture top matches across the funnel and the table (SM-1)");
            // What the two writes compose to is the mode's own shape, and the composition
            // is the assertion: two stores each hold their own route's single translate
            // (7.0), while the cutover's one store holds both routes' writes composed
            // (14.0) - a funnel write lost on its way to the table would read 7.0 there.
            assertEquals(RenderStateTable.SINGLE_TABLE ? 14.0f : 7.0f, tableUnit1[12], 0.0f,
                    "unit 1's top carries the funnel write and the table write, composed as the mode composes them");
            assertEquals(1.0f, tableUnit0[0], 0.0f);
            assertEquals(0.0f, tableUnit0[12], 0.0f, "unit 0's stack was not written");
        } finally {
            immediate.activeTextureUnit(1);
            immediate.matrixModeGl(RenderStateTable.GL_TEXTURE);
            immediate.loadIdentity();
            immediate.matrixModeGl(RenderStateTable.GL_MODELVIEW);
            immediate.activeTextureUnit(unitBefore);
        }
    }

    @Test
    void theBeforeChangeFlushObservesTheOldValueAndOnlyOnAChange() {
        RenderStateTable fresh = new RenderStateTable();
        fresh.setFlushOnChange(true);
        NativeRasterState raster = NativeRasterState.current();
        AtomicReference<Integer> seenAtFlush = new AtomicReference<>();
        AtomicInteger flushes = new AtomicInteger();
        raster.beforeChange(() -> {
            flushes.incrementAndGet();
            seenAtFlush.set(fresh.blendSrcRgb());
        });
        try {
            fresh.setBlendFuncSeparate(0x0302, 0x0303, 1, 0);
            assertEquals(1, flushes.get());
            assertEquals(Integer.valueOf(RenderStateTable.GL_ONE), seenAtFlush.get(),
                    "the deferred-glyph flush runs under the state before the change (SM-2)");
            assertEquals(0x0302, fresh.blendSrcRgb());
            seenAtFlush.set(null);
            fresh.setBlendFuncSeparate(0x0302, 0x0303, 1, 0);
            assertEquals(1, flushes.get(), "a write that changes nothing flushes nothing");
            assertNull(seenAtFlush.get());
        } finally {
            raster.beforeChange(null);
        }
    }

    @Test
    void aDualWriteSequenceLeavesTheParityHashesIdentical() {
        Lane2ImmediateState immediate = this.mirror.immediate();
        NativeRasterState raster = NativeRasterState.current();
        ImmediateFogState fog = ImmediateFogState.current();
        // Pin the funnel's own modelview to identity so its light fold and the table's agree.
        immediate.copyMatricesFrom(identity(), identity());

        this.mirror.setBlendEnabled(true);
        this.table.setBlendEnabled(true);
        this.mirror.setBlendFuncSeparate(0x0302, 0x0303, 1, 0);
        // The GSM route's second landing for the factors: the backend path writes them
        // through the funnel into the raster ledger, the household's factor holder.
        immediate.blendFunc(0x0302, 0x0303, 1, 0);
        this.table.setBlendFuncSeparate(0x0302, 0x0303, 1, 0);
        raster.blendEquation(RenderStateTable.GL_FUNC_ADD, 0x800A);
        this.table.setBlendEquation(RenderStateTable.GL_FUNC_ADD, 0x800A);
        this.mirror.setDepthTestEnabled(false);
        this.table.setDepthTestEnabled(false);
        this.mirror.setDepthWriteEnabled(false);
        this.table.setDepthWriteEnabled(false);
        this.mirror.setDepthFunc(514);
        // The depth function's household holder is the funnel, not the mirror: the backend
        // path and the excursion write-back both land it there.
        immediate.depthFunc(514);
        this.table.setDepthFunc(514);
        immediate.alphaTestEnabled(true);
        this.table.setAlphaTestEnabled(true);
        this.mirror.setAlphaFunc(513, 0.25f);
        immediate.alphaFunc(513, 0.25f);
        this.table.setAlphaFunc(513, 0.25f);
        this.mirror.setCullEnabled(true);
        this.mirror.setCullFace(Lane2StateMirror.GL_FRONT);
        this.table.setCullEnabled(true);
        this.table.setCullFace(RenderStateTable.GL_FRONT);
        this.mirror.setColorMask(false, true, false, true);
        this.table.setColorMask(false, true, false, true);
        this.mirror.setColor(0.1f, 0.2f, 0.3f, 0.4f);
        this.table.setColor(0.1f, 0.2f, 0.3f, 0.4f);
        this.mirror.setTexture2dEnabled(false);
        this.table.setTexture2dEnabled(false);
        this.mirror.setActiveTextureUnit(1);
        this.table.setActiveTextureUnit(1);
        this.mirror.bindTexture(77);
        this.table.bindTexture(77);
        immediate.shadeModel(Lane2ImmediateState.SHADE_FLAT);
        this.table.setShadeModel(7424);
        immediate.lightingEnabled(true);
        this.table.setLightingEnabled(true);
        immediate.lightEnabled(1, true);
        this.table.setLightEnabled(1, true);
        immediate.setLightPosition(0, 0.5f, 0.25f, 1.0f);
        this.table.setLightPosition(0, 0.5f, 0.25f, 1.0f);
        immediate.setLightDiffuse(0, 0.9f, 0.8f, 0.7f);
        this.table.setLightDiffuse(0, 0.9f, 0.8f, 0.7f);
        immediate.setLightAmbient(0.3f, 0.3f, 0.3f);
        this.table.setLightAmbient(0.3f, 0.3f, 0.3f);
        fog.enabled(true);
        this.table.setFogEnabled(true);
        fog.parameter(0x0B65, 0x2600);
        this.table.setFogParameter(0x0B65, 0x2600);
        fog.parameter(0x0B62, 0.5f);
        this.table.setFogParameter(0x0B62, 0.5f);
        fog.parameter(0x0B63, 2.0f);
        this.table.setFogParameter(0x0B63, 2.0f);
        fog.parameter(0x0B64, 40.0f);
        this.table.setFogParameter(0x0B64, 40.0f);
        fog.color(0.1f, 0.2f, 0.3f);
        this.table.setFogColor(0.1f, 0.2f, 0.3f, 1.0f);
        float[] projection = identity();
        projection[0] = 0.5f;
        projection[5] = 0.25f;
        this.mirror.setProjectionMatrix(projection);
        this.table.setProjectionMatrix(projection);
        // The texture tops, written non-identity on both owners and both units, so the hash
        // comparison covers them with values no earlier test in this JVM can have left behind.
        float[] textureTop = identity();
        textureTop[12] = 9.0f;
        NativeTextureBindings bindings = NativeTextureBindings.current();
        int unitBefore = bindings.activeUnit();
        try {
            bindings.activeUnit(0);
            immediate.setMatrix(Lane2ImmediateState.MATRIX_MODE_TEXTURE, textureTop);
            bindings.activeUnit(1);
            immediate.setMatrix(Lane2ImmediateState.MATRIX_MODE_TEXTURE, textureTop);
        } finally {
            bindings.activeUnit(unitBefore);
        }
        this.table.setMatrixMode(RenderStateTable.GL_TEXTURE);
        this.table.setActiveTextureUnit(0);
        this.table.setCurrentMatrix(textureTop);
        this.table.setActiveTextureUnit(1);
        this.table.setCurrentMatrix(textureTop);
        this.table.setMatrixMode(RenderStateTable.GL_MODELVIEW);
        this.mirror.pushMatrix();
        this.table.pushMatrix();
        this.mirror.translate(3.0f, 4.0f, 5.0f);
        this.table.translate(3.0f, 4.0f, 5.0f);

        if (RenderStateTable.SINGLE_TABLE) {
            // Under the cutover the household is a projection of the table, adopted
            // at the Lane 3 boundary (DirectGlDispatcher.enterLane3): funnel-routed
            // writes above (the blend factors are the measured case) land in the
            // table alone and reach the household's ledgers only at that adoption.
            // The parity contract in this mode is that the adoption is faithful, so
            // run it before comparing the hashes. In the legacy/parity configuration
            // the dual writes above already keep the two stores in step and no
            // adoption is part of the route.
            this.table.syncToHousehold();
        }

        assertEquals(StateParityAudit.legacyHash(), this.table.stateHash(),
                "every field group written on both routes hashes identically");
        StateParityAudit.checkDraw("interop");
        assertEquals(0L, StateParityAudit.driftCount(),
                "the audit at a draw finds no drift after the dual-write sequence");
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
