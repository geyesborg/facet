package org.soutalab.facet.vulkan.lane2;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.soutalab.facet.glcompat.backend.DirectGlExecutor;
import org.soutalab.facet.vulkan.ImmediateFogState;
import org.soutalab.facet.vulkan.NativeRasterState;
import org.soutalab.facet.vulkan.NativeTextureBindings;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The parity audit's own contract, in the only home it can still be staged in: a
 * dual-write sequence over every field group - the same writes down the household route
 * and down the table route - leaves the legacy hash and the table hash identical, and
 * the audit at a draw finds no drift.
 * <p>
 * The contract is about two stores kept in step by dual writes, so it presupposes two
 * stores. Under the single-table cutover the funnel delegates to the table and there is
 * no second store to write, which is why this class does not run in the default test
 * JVM: the {@code parityTest} task in this module's build runs it in a JVM pinned to
 * the parity configuration ({@code -Dfacet.debug.probes=facet.state.singleTable=false,
 * facet.state.singleTableParity=true} - the same pin the parity leg arms), the default
 * {@code test} task excludes the class, and {@code test} depends on {@code parityTest}
 * so the contract runs wherever the suite runs. The sequence and every assertion are
 * the ones the interop suite carried before the cutover; nothing here is adapted to
 * the delegation, because a contract restaged through the adoption would be a
 * different contract.
 */
class RenderStateTableDualWriteParityTest {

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
     * JVM. Pop every stack back to its base and identity it, whatever the test left.
     * (The same restore the interop suite carries; the two classes share the singleton.)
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
