package org.soutalab.facet.vulkan;

import org.soutalab.facet.vulkan.lane2.Lane2ImmediateState;

/**
 * The two per-replay values whose inputs change far less often than the replay count: the lit payload and the
 * depth-remapped projection.
 * <p>
 * Measured need, leg {@code r16b-model-growth-4k} (Supersymmetry, AMD RX 6400, world): the pack asked for 2,509,753
 * model replays in 112 frames and the enqueue path took 781 ms for them, about 311 ns a replay. Two of the things a
 * replay builds depend on values that did not change between most consecutive replays:
 * <ul>
 *   <li>the lit payload ({@code GroupLighting.facet$lightParams}) is the inverse of the modelview's upper
 *       3x3 times the two light directions, two normalisations and the ambient/diffuse copy - a 3x3 inverse and two
 *       square roots per replay. It reads only {@code modelView[0..10]} (the rotation; the translation at 12..14 is
 *       never read), {@code state[8]} and the light state, whose {@link Lane2ImmediateState#lightGeneration()} moves on every
 *       light change. A scene of upright entities and block entities replays many rotations that are exactly equal.
 *   <li>the projection remap is a 4x4 multiply of the live projection with a constant matrix, and the projection is
 *       installed per pass, not per replay.
 * </ul>
 * Both answers are pure functions of the inputs kept here, so a hit returns the same bytes a recomputation would: this
 * cache can only skip work, never change a draw. The counters make the hit rate measurable - a replay path that saves
 * nothing on a scene whose rotations all differ must not be claimed as a win.
 * <p>
 * Not thread safe; render thread only.
 */
final class ModelReplayInputCache {

    /** The nine rotation floats of the modelview the light payload was built from, in the order they are read. */
    private static final int[] ROTATION = {0, 1, 2, 4, 5, 6, 8, 9, 10};
    private static final int ROTATION_FLOATS = ROTATION.length;

    /**
     * {@return whether two modelviews carry the same nine rotation floats the lit payload reads}.
     * <p>
     * The single owner of that list: {@code GroupLighting.facet$lightParams} reads the payload from a
     * {@link #copyRotation} of the modelview, and {@link #reuseLightPayload} asks this comparison, so the cache's key
     * and the function's inputs cannot drift. It is deliberately <em>not</em> the model replay's hit test: that
     * compares the payload's twenty bytes, because the payload is invariant under a change of modelview (the inverse
     * of the rotation cancels the rotation the light was set under). A guard keyed on this pair was measured to serve
     * zero of 2,940,981 replays of the pack's scene while the bytes repeated (leg {@code r19b-fastpath}).
     */
    static boolean sameRotation(float[] modelView, float[] rotation) {
        if (modelView == null || modelView.length < 11 || rotation == null || rotation.length < ROTATION_FLOATS) {
            return false;
        }
        return modelView[0] == rotation[0] && modelView[1] == rotation[1] && modelView[2] == rotation[2]
                && modelView[4] == rotation[3] && modelView[5] == rotation[4] && modelView[6] == rotation[5]
                && modelView[8] == rotation[6] && modelView[9] == rotation[7] && modelView[10] == rotation[8];
    }

    /** Copies the nine rotation floats the payload is built from, so its inputs are named in one place. */
    static void copyRotation(float[] modelView, float[] out) {
        out[0] = modelView[0];
        out[1] = modelView[1];
        out[2] = modelView[2];
        out[3] = modelView[4];
        out[4] = modelView[5];
        out[5] = modelView[6];
        out[6] = modelView[8];
        out[7] = modelView[9];
        out[8] = modelView[10];
    }

    /**
     * The cache is always on, pinned: it was the control arm for measurement (with it off, both {@code reuse*}
     * answered false for every replay - the counters then read all misses - and the path did exactly the work it
     * did before the cache existed, so the difference in {@code modelEnqueueMicrosPerCall} was the cache's own,
     * measurable against the same jar in the same scene rather than as a cross-leg comparison), and the on side
     * was adopted.
     */
    static final boolean ENABLED = true;

    private final float[] lightRotation = new float[ROTATION_FLOATS];
    private long lightGeneration = Long.MIN_VALUE;
    private boolean lightValid;

    /**
     * The projection version the remap was built from. The projection is a stack ({@code glLoadMatrix}/{@code glOrtho}/
     * {@code glPushMatrix}), and every mutation of it bumps this number, so equal numbers mean the same sixteen floats -
     * a comparison of contents would read the same sixteen floats again to learn it.
     */
    private long projectionVersion = Long.MIN_VALUE;
    private boolean projectionValid;
    /**
     * The clip depth mode the remap was built under (R-287 residual seat 2):
     * {@code glClipControl} mutates no matrix stack, so the projection version
     * alone cannot see a ZERO_TO_ONE flip - the same sixteen floats remap
     * differently under each mode.
     */
    private int projectionClipDepthMode = Integer.MIN_VALUE;

    private long lightHits;
    private long lightMisses;
    private long projectionHits;
    private long projectionMisses;

    /**
     * Asks whether the light payload can be reused, and counts the answer as a hit or a miss: every call is one of the
     * two, so the pair is the number of rewrites this cache avoided and the number it could not.
     *
     * @param generation {@link Lane2ImmediateState#lightGeneration()} now
     * @param modelView  the replay's modelview, column-major, which the payload is derived from
     * @return whether the payload built for the same generation and rotation is still the right one
     */
    boolean reuseLightPayload(long generation, float[] modelView) {
        boolean reuse = ENABLED && this.lightValid && this.lightGeneration == generation && sameRotation(modelView);
        if (reuse) {
            this.lightHits++;
        } else {
            this.lightMisses++;
        }
        return reuse;
    }

    /** Records the inputs the payload was just built from. */
    void noteLightPayload(long generation, float[] modelView) {
        float[] dst = this.lightRotation;
        dst[0] = modelView[0];
        dst[1] = modelView[1];
        dst[2] = modelView[2];
        dst[3] = modelView[4];
        dst[4] = modelView[5];
        dst[5] = modelView[6];
        dst[6] = modelView[8];
        dst[7] = modelView[9];
        dst[8] = modelView[10];
        this.lightGeneration = generation;
        this.lightValid = true;
    }

    private boolean sameRotation(float[] modelView) {
        if (modelView == null || modelView.length < 11) {
            return false;
        }
        float[] rot = this.lightRotation;
        return modelView[0] == rot[0] && modelView[1] == rot[1] && modelView[2] == rot[2]
                && modelView[4] == rot[3] && modelView[5] == rot[4] && modelView[6] == rot[5]
                && modelView[8] == rot[6] && modelView[9] == rot[7] && modelView[10] == rot[8];
    }

    /**
     * Asks whether the remapped projection can be reused, counting the answer like {@link #reuseLightPayload}.
     *
     * @param version {@link Lane2ImmediateState#projectionVersion()} at the moment the live projection was read
     * @return whether the remapped projection built from the same projection is still the right one
     */
    boolean reuseProjection(long version) {
        return reuseProjection(version, ClipControlState.current().depthMode());
    }

    boolean reuseProjection(long version, int clipDepthMode) {
        boolean reuse = ENABLED && this.projectionValid && this.projectionVersion == version
                && this.projectionClipDepthMode == clipDepthMode;
        if (reuse) {
            this.projectionHits++;
        } else {
            this.projectionMisses++;
        }
        return reuse;
    }

    /** Records the projection version the remap was just built from. */
    void noteProjection(long version) {
        noteProjection(version, ClipControlState.current().depthMode());
    }

    void noteProjection(long version, int clipDepthMode) {
        this.projectionVersion = version;
        this.projectionClipDepthMode = clipDepthMode;
        this.projectionValid = true;
    }

    /** {@return the hit/miss census, for the report line}. */
    String describe() {
        return "light[hit=" + this.lightHits + " miss=" + this.lightMisses + "]"
                + " projection[hit=" + this.projectionHits + " miss=" + this.projectionMisses + "]";
    }
}
