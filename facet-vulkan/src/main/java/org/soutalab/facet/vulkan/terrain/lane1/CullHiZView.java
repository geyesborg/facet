package org.soutalab.facet.vulkan.terrain.lane1;

import org.soutalab.facet.core.FacetDebugFlags;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/**
 * The cull shader's Hi-Z uniform block (issue #429 section 14): the previous-frame occlusion test's inputs.
 * <p>
 * Layout is {@code std140}, 80 bytes: a column-major camera-relative view-projection matrix at offset 0, then
 * {@code vec4 hiZParams} at offset 64 carrying
 * <ul>
 *   <li>{@code x} - the motion margin in blocks the box is widened by (previous-frame data is one frame stale),</li>
 *   <li>{@code y} - the depth sign ({@code +1} when a larger stored depth is nearer, {@code -1} for the
 *   opposite projection),</li>
 *   <li>{@code z} - reserved (written as 0, so the block's bytes are deterministic),</li>
 *   <li>{@code w} - the enable flag: {@code 1} only when the pyramid holds a previous frame's depth.</li>
 * </ul>
 * <p>
 * The matrix is the same camera-relative view-projection the draw stage already receives - the cull runs in the
 * same space, so the test projects with the identical transform the frame will use.
 * <p>
 * <b>Default is off.</b> The test is opt-in ({@code -Dfacet.debug.probes=facet.lane1.hiZOcclusion=true}) until
 * the K3 fixture gate has measured it in a real frame: an unverified occlusion test that over-culls is
 * terrain disappearing, and the conservative baseline (frustum only) is what the default must keep. The
 * depth-sign default ({@code +1}) is the reverse-Z reading the Hi-Z build's MAX reduction implies; the gate is
 * what confirms it against the projected geometry.
 */
public final class CullHiZView {

    /** std140 size: mat4 + vec4. */
    public static final int BYTES = 80;
    /** The Hi-Z build's push constant: {@code ivec2(level, reduceMax)}. */
    public static final int HIZ_PUSH_BYTES = 8;
    public static final int MATRIX_OFFSET = 0;
    public static final int PARAMS_OFFSET = 64;

    /** Kill/enable switch, via the probes property (the direct {@code -Dfacet.*} surface is full). */
    private static final boolean ENABLED = FacetDebugFlags.probeBool("facet.lane1.hiZOcclusion", false);
    private static final float MARGIN_BLOCKS =
            (float) FacetDebugFlags.probeInt("facet.lane1.hiZMarginBlocks", 2).intValue();
    private static final float DEPTH_SIGN =
            (float) FacetDebugFlags.probeInt("facet.lane1.hiZDepthSign", 1).intValue();

    private CullHiZView() {
    }

    /** {@return whether the occlusion test is switched on at all}. */
    public static boolean enabled() {
        return ENABLED;
    }

    /** {@return the motion margin the box is widened by, in blocks (never negative)}. */
    public static float marginBlocks() {
        return Math.max(0.0f, MARGIN_BLOCKS);
    }

    /** {@return {@code +1} when larger stored depth is nearer (reverse-Z), {@code -1} otherwise}. */
    public static float depthSign() {
        return DEPTH_SIGN >= 0.0f ? 1.0f : -1.0f;
    }

    /**
     * {@return whether the Hi-Z build reduces with MAX (normal-Z: the largest stored depth is the farthest
     * occluder) rather than MIN (reverse-Z: the smallest is the farthest)}.
     * <p>
     * The pyramid's contract is "the farthest occluder in this cell", because that is the value a coverage proof
     * needs: every occluder in the cell is in front of the box's far face when the farthest one is. With a MAX
     * reduction the stored maximum is the farthest depth for a normal-Z projection; for reverse-Z the farthest
     * is the minimum, so the build reduces the other way.
     */
    public static boolean reduceMax() {
        return depthSign() < 0.0f;
    }

    /**
     * Writes the block for one dispatch.
     *
     * @param out        the mapped uniform buffer, at least {@link #BYTES} writable
     * @param viewProj16 column-major camera-relative view-projection
     * @param pyramidValid whether the pyramid holds a previous frame's depth
     */
    public static void write(MemorySegment out, float[] viewProj16, boolean pyramidValid) {
        for (int i = 0; i < 16; i++) {
            out.set(ValueLayout.JAVA_FLOAT, MATRIX_OFFSET + (long) i * Float.BYTES,
                    i < viewProj16.length ? viewProj16[i] : 0.0f);
        }
        out.set(ValueLayout.JAVA_FLOAT, PARAMS_OFFSET, marginBlocks());
        out.set(ValueLayout.JAVA_FLOAT, PARAMS_OFFSET + 4L, depthSign());
        out.set(ValueLayout.JAVA_FLOAT, PARAMS_OFFSET + 8L, 0.0f);
        out.set(ValueLayout.JAVA_FLOAT, PARAMS_OFFSET + 12L, pyramidValid ? 1.0f : 0.0f);
    }
}
