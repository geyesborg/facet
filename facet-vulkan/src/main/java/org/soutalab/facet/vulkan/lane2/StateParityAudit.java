package org.soutalab.facet.vulkan.lane2;

import org.soutalab.facet.core.state.RenderStateKey;
import org.soutalab.facet.vulkan.ImmediateFogState;
import org.soutalab.facet.vulkan.NativeRasterState;

/**
 * The Step 2 parity audit (NEON-FINALFORM-2026-12-08 §3.2): with the probe
 * {@code facet.state.singleTableParity} on, the legacy household stays authoritative and
 * {@link RenderStateTable} is written alongside it on every route; at each draw's state
 * capture this class hashes both sides over one canonical field order and reports any
 * divergence as {@code FACET_STATE_PARITY_DRIFT}. The Step 2 acceptance gate is a drift
 * count of zero across 600 frames in every scene on both fixtures (a leg-queue measurement;
 * this class only produces the marker and the count).
 *
 * <p>The legacy walk's canonical sources are the same ones
 * {@link RenderStateTable#syncFromHousehold()} adopts from, one per field group: the mirror
 * for the GlStateManager-carried state, the raster ledger for the blend equations and the
 * cull pair, the funnel's immediate state for the alpha-test flag, the lighting payload, the
 * shade model and the texture tops, the fog owner for fog, and the register for the bound
 * texture, the modelview top and its depth. The mixing steps are the table's own, so the two
 * hashes are comparable by construction rather than by parallel reimplementation.
 *
 * <p>Cost: one hash walk per draw, and only while the probe is on. With the probe off
 * {@link #checkDraw(String)} returns on its first test and nothing in the game calls the
 * legacy walk.
 */
public final class StateParityAudit {

    /** How many drift lines are printed before the audit goes quiet (the count keeps running). */
    private static final int PRINT_BUDGET = 16;

    private static long driftCount;
    private static int printed;

    private static final float[] SCRATCH = new float[RenderStateTable.MATRIX_FLOATS];

    private StateParityAudit() {
    }

    /** Whether the parity shadow is in force for this process. */
    public static boolean enabled() {
        return RenderStateTable.PARITY;
    }

    /** Total drifts observed since the last {@link #reset()}. */
    public static long driftCount() {
        return driftCount;
    }

    /** Test seat: forgets every drift observed so far. */
    public static void reset() {
        driftCount = 0L;
        printed = 0;
    }

    /**
     * Compares the legacy household against the single table at a draw's state capture.
     * A no-op unless the parity probe is on.
     *
     * @param where the capture point's name, carried into the drift line for attribution
     */
    public static void checkDraw(String where) {
        if (!RenderStateTable.PARITY) {
            return;
        }
        long legacy = legacyHash();
        long table = RenderStateTable.current().stateHash();
        if (legacy == table) {
            return;
        }
        driftCount++;
        if (printed < PRINT_BUDGET) {
            printed++;
            System.out.println("FACET_STATE_PARITY_DRIFT where=" + where
                    + " legacy=" + Long.toHexString(legacy)
                    + " table=" + Long.toHexString(table)
                    + " count=" + driftCount);
        }
    }

    /** The legacy household hashed in {@link RenderStateTable#stateHash()}'s canonical order. */
    public static long legacyHash() {
        Lane2StateMirror mirror = Lane2StateMirror.current();
        Lane2ImmediateState immediate = mirror.immediate();
        NativeRasterState raster = NativeRasterState.current();
        ImmediateFogState fog = ImmediateFogState.current();

        long h = 0xcbf29ce484222325L;
        h = RenderStateTable.mix(h, mirror.blendEnabled() ? 1 : 0);
        h = RenderStateTable.mix(h, mirror.blendSrcRgb());
        h = RenderStateTable.mix(h, mirror.blendDstRgb());
        h = RenderStateTable.mix(h, mirror.blendSrcAlpha());
        h = RenderStateTable.mix(h, mirror.blendDstAlpha());
        h = RenderStateTable.mix(h, raster.blendEquationRgb());
        h = RenderStateTable.mix(h, raster.blendEquationAlpha());
        // The mirror publishes its depth pair only through the register key, so the key is
        // the canonical read for those two (the same source syncFromHousehold adopts from).
        h = RenderStateTable.mix(h, mirror.register().key().depthTestEnabled() ? 1 : 0);
        h = RenderStateTable.mix(h, mirror.register().key().depthWriteEnabled() ? 1 : 0);
        h = RenderStateTable.mix(h, mirror.depthFunc());
        h = RenderStateTable.mix(h, immediate.alphaTestEnabled() ? 1 : 0);
        h = RenderStateTable.mix(h, mirror.alphaFunc());
        h = RenderStateTable.mix(h, Float.floatToIntBits(mirror.alphaRef()));
        h = RenderStateTable.mix(h, legacyCullMode(raster));
        h = RenderStateTable.mix(h, mirror.colorWriteMask());
        h = RenderStateTable.mix(h, Float.floatToIntBits(mirror.colorRed()));
        h = RenderStateTable.mix(h, Float.floatToIntBits(mirror.colorGreen()));
        h = RenderStateTable.mix(h, Float.floatToIntBits(mirror.colorBlue()));
        h = RenderStateTable.mix(h, Float.floatToIntBits(mirror.colorAlpha()));
        h = RenderStateTable.mix(h, mirror.texture2dEnabled() ? 1 : 0);
        h = RenderStateTable.mix(h, mirror.activeTextureUnit());
        h = RenderStateTable.mix(h, mirror.register().boundTextureId());
        h = RenderStateTable.mix(h, RenderStateTable.glShadeModel(immediate.shadeModel()));
        h = RenderStateTable.mix(h, immediate.lightingEnabled() ? 1 : 0);
        h = RenderStateTable.mix(h, immediate.lightsEnabledMask());
        for (float v : immediate.lightDirections()) {
            h = RenderStateTable.mix(h, Float.floatToIntBits(v));
        }
        for (float v : immediate.lightDiffuse()) {
            h = RenderStateTable.mix(h, Float.floatToIntBits(v));
        }
        for (float v : immediate.lightAmbient()) {
            h = RenderStateTable.mix(h, Float.floatToIntBits(v));
        }
        h = RenderStateTable.mix(h, fog.enabled() ? 1 : 0);
        h = RenderStateTable.mix(h, fog.glMode());
        h = RenderStateTable.mix(h, Float.floatToIntBits(fog.getFogDensity()));
        h = RenderStateTable.mix(h, Float.floatToIntBits(fog.getFogStart()));
        h = RenderStateTable.mix(h, Float.floatToIntBits(fog.getFogEnd()));
        float[] fogColor = fog.getFogColor();
        h = RenderStateTable.mix(h, Float.floatToIntBits(fogColor[0]));
        h = RenderStateTable.mix(h, Float.floatToIntBits(fogColor[1]));
        h = RenderStateTable.mix(h, Float.floatToIntBits(fogColor[2]));
        h = RenderStateTable.mix(h, Float.floatToIntBits(fog.colorAlpha()));
        h = RenderStateTable.mix(h, fog.radialRequested() ? 1 : 0);
        h = RenderStateTable.mix(h, mirror.matrixMode());
        h = RenderStateTable.mix(h, mirror.register().matrixDepth());
        mirror.register().currentMatrix(SCRATCH);
        h = mixFloats(h, SCRATCH);
        mirror.projectionMatrix(SCRATCH);
        h = mixFloats(h, SCRATCH);
        h = mixFloats(h, immediate.textureMatrix(0));
        h = mixFloats(h, immediate.textureMatrix(1));
        h = RenderStateTable.mix(h, legacyKey(mirror, raster).value());
        return h;
    }

    private static long mixFloats(long h, float[] values) {
        for (float v : values) {
            h = RenderStateTable.mix(h, Float.floatToIntBits(v));
        }
        return h;
    }

    /** The ledger's (enabled, face) pair as a key cull mode: the table's derivation, on the legacy side. */
    private static int legacyCullMode(NativeRasterState raster) {
        if (!raster.cullEnabled()) {
            return RenderStateKey.CULL_OFF;
        }
        return switch (raster.cullFace()) {
            case RenderStateTable.GL_FRONT -> RenderStateKey.CULL_FRONT;
            case RenderStateTable.GL_FRONT_AND_BACK -> RenderStateKey.CULL_FRONT_AND_BACK;
            default -> RenderStateKey.CULL_BACK;
        };
    }

    /**
     * The legacy side's key projection over the fields the table owns, in the table's
     * encoding. The register key itself also carries the converter-owned bits, which the
     * table's projection leaves at their defaults, so the comparison is built from the
     * field sources rather than read off the register key.
     */
    private static RenderStateKey legacyKey(Lane2StateMirror mirror, NativeRasterState raster) {
        return RenderStateKey.builder()
                .blendEnabled(mirror.blendEnabled())
                .depthTestEnabled(mirror.register().key().depthTestEnabled())
                .depthWriteEnabled(mirror.register().key().depthWriteEnabled())
                .cullMode(legacyCullMode(raster))
                .colorWriteMask(mirror.colorWriteMask())
                .activeTextureUnit(mirror.activeTextureUnit())
                .build();
    }
}
