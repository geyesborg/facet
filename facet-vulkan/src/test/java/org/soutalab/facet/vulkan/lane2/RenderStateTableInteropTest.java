package org.soutalab.facet.vulkan.lane2;

import com.sun.management.ThreadMXBean;
import java.lang.management.ManagementFactory;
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
import static org.junit.jupiter.api.Assertions.assertTrue;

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
        // The excursion seed reads the game's active unit from the native texture
        // ledger (q-0957), so the ledger is part of the household this reset owns.
        NativeTextureBindings.current().activeUnit(0);
        this.table = RenderStateTable.current();
        this.table.reset();
        this.table.setFlushOnChange(true);
        this.exec = DirectGlExecutor.EXECUTOR;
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
        // The native texture ledger's unit is a JVM-wide singleton the excursion
        // seed now reads (q-0957): hand it back at the default unit.
        NativeTextureBindings.current().activeUnit(0);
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
        // In production the GSM route reaches the native texture ledger through the
        // GL body the mixin mirrors, so the ledger's unit moves with the mirror's;
        // the excursion seed reads the unit from that ledger (q-0957).
        NativeTextureBindings.current().activeUnit(2);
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

    /**
     * The exit adoption runs once per Lane 3 excursion, i.e. once per top-level raw-GL call a
     * mod makes. It must carry both texture units' tops into the table exactly, and it must do
     * so without a per-call allocation: it used to take two sixteen-float snapshot copies of
     * the texture tops only to arraycopy them, 160 bytes per excursion.
     */
    @Test
    void theExitAdoptionKeepsBothTextureTopsAndAllocatesNothing() {
        Lane2ImmediateState immediate = this.mirror.immediate();
        int unitBefore = immediate.activeTextureUnit();
        try {
            immediate.activeTextureUnit(0);
            immediate.matrixModeGl(RenderStateTable.GL_TEXTURE);
            immediate.translate(2.0, 3.0, 0.0);
            immediate.activeTextureUnit(1);
            immediate.matrixModeGl(RenderStateTable.GL_TEXTURE);
            immediate.translate(5.0, 0.0, 0.0);
            immediate.activeTextureUnit(unitBefore);
            immediate.matrixModeGl(RenderStateTable.GL_MODELVIEW);
            float[] expect0 = immediate.textureMatrix(0);
            float[] expect1 = immediate.textureMatrix(1);

            this.table.syncFromHousehold();
            float[] tableUnit0 = new float[16];
            float[] tableUnit1 = new float[16];
            this.table.textureMatrix(0, tableUnit0);
            this.table.textureMatrix(1, tableUnit1);
            assertArrayEquals(expect0, tableUnit0, 0.0f, "unit 0's texture top is adopted exactly");
            assertArrayEquals(expect1, tableUnit1, 0.0f, "unit 1's texture top is adopted exactly");
            assertEquals(2.0f, tableUnit0[12], 0.0f);
            assertEquals(3.0f, tableUnit0[13], 0.0f);
            assertEquals(5.0f, tableUnit1[12], 0.0f);

            ThreadMXBean mx = (ThreadMXBean) ManagementFactory.getThreadMXBean();
            long tid = Thread.currentThread().threadId();
            int rounds = 10_000;
            long before = mx.getThreadAllocatedBytes(tid);
            for (int i = 0; i < rounds; i++) {
                this.table.syncFromHousehold();
            }
            long allocated = mx.getThreadAllocatedBytes(tid) - before;
            this.table.textureMatrix(0, tableUnit0);
            this.table.textureMatrix(1, tableUnit1);
            assertArrayEquals(expect0, tableUnit0, 0.0f, "repeated adoption leaves unit 0's top unchanged");
            assertArrayEquals(expect1, tableUnit1, 0.0f, "repeated adoption leaves unit 1's top unchanged");
            // The old snapshot copies cost 2 x 80 bytes per call, ~1.6 MB over these rounds.
            assertTrue(allocated < 64 * 1024,
                    "syncFromHousehold allocated " + allocated + " bytes over " + rounds + " calls");
        } finally {
            immediate.activeTextureUnit(unitBefore);
            immediate.matrixModeGl(RenderStateTable.GL_MODELVIEW);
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

}
