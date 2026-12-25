package org.soutalab.facet.vulkan;

/**
 * Phase 1 of the guiBatch group-open reduction (q-facet-v040-2579): the pure decision for the
 * GUI section's A-B-A second open group slot.
 *
 * <p>The merge census in {@code Lane2ImmediateRecorder} has counted this ceiling for a long
 * time: an opening whose key (format, texture, state key) equals the group <em>before</em> the
 * one just closed is an A-B-A alternation. Moving the new batch back into A changes the
 * picture unless one of two conditions holds:
 * <ul>
 *   <li>the batch is order-free — blending off, depth test on, depth write on — so its
 *       fragments commute with everything B drew, or</li>
 *   <li>the batch's screen rectangle is disjoint from B's rectangle union, so nothing B
 *       drew can be over or under it.</li>
 * </ul>
 * Rectangles are closed: touching edges count as overlap (a shared edge pixel can be
 * covered by both), matching {@code Lane2ImmediateRecorder.facet$rectsOverlap}.
 *
 * <p>This class is the production decision function, extracted so the recorder's
 * huge {@code submitImmediateBatchBody} does not grow and so the truth table is fixed by a
 * device-free contract test that executes this code (never a source scan).
 */
final class GuiAbaMergeGate {

    private GuiAbaMergeGate() {
    }

    /** The A-B-A key equality: the offered batch's key against the group before the closing one. */
    static boolean keyMatches(int prevFormatId, int prevTexture, long prevStateKey,
                              int formatId, int texture, long stateKey) {
        return prevFormatId == formatId && prevTexture == texture && prevStateKey == stateKey;
    }

    /**
     * Which park an offer reopens (q-facet-v040-2587): 0 for the newest park (the group
     * just closed), 1 for the previous park, -1 for neither. The previous park is the A of
     * the A-B-A alternation this gate exists for: when only it matches the offer's key, it
     * - not the just-closed B - is the reopen target.
     */
    static int selectReopenPark(boolean newestKeyMatches, boolean previousKeyMatches) {
        if (newestKeyMatches) return 0;
        if (previousKeyMatches) return 1;
        return -1;
    }

    /** Order freedom, the census's own terms: opaque, depth-tested, depth-writing. */
    static boolean orderFree(boolean blendEnabled, boolean depthTestEnabled, boolean depthMask) {
        return !blendEnabled && depthTestEnabled && depthMask;
    }

    /** Closed rectangles: disjoint only when strictly separated on some axis. */
    static boolean rectsDisjoint(float[] a, float[] b) {
        return a[2] < b[0] || b[2] < a[0] || a[3] < b[1] || b[3] < a[1];
    }

    /**
     * The full gate. All terms are required: the second slot exists only inside the GUI
     * section and only under its kill switch; the key must be the A-B-A key; and the move
     * must be invisible, by order freedom or by rectangle disjointness.
     */
    static boolean canMergeIntoSecondSlot(boolean guiSectionActive, boolean slotEnabled,
                                          boolean keyMatches, boolean orderFree, boolean rectsDisjoint) {
        return guiSectionActive && slotEnabled && keyMatches && (orderFree || rectsDisjoint);
    }

    /**
     * The previous-park gate (#5110). Reopening the previous park does not move only the
     * offered batch: the parked group A itself is removed from before the intervening
     * group B and re-appended after it, so A1 crosses B as well. The order-free branch
     * covers that move (A1 shares the offered batch's key/state, so the same order
     * freedom applies), but the disjoint branch as checked for the newest park covers
     * only the offered batch against B. A previous-park reopen on the disjoint branch
     * therefore additionally requires the parked group's own rectangle to be disjoint
     * from the intervening union; a parked rectangle that was never captured counts as
     * not disjoint, so the branch refuses rather than guesses.
     */
    static boolean canMergeIntoPreviousSlot(boolean guiSectionActive, boolean slotEnabled,
                                            boolean keyMatches, boolean orderFree,
                                            boolean offeredDisjoint, boolean parkedDisjoint) {
        return guiSectionActive && slotEnabled && keyMatches
                && (orderFree || (offeredDisjoint && parkedDisjoint));
    }

    /**
     * Whether the live clip is the one a parked group was captured under (#5111): the
     * comparison is between two clips, not two boxes - the test being enabled and a box
     * having been set are part of the state, exactly as in
     * {@code GroupChange.facet$sameScissor} for an open group.
     */
    static boolean scissorMatches(boolean capturedEnabled, int[] capturedBox, boolean liveApplies,
                                  int liveX, int liveY, int liveWidth, int liveHeight) {
        boolean capturedApplies = capturedEnabled && capturedBox != null;
        if (capturedApplies != liveApplies) {
            return false;
        }
        if (!liveApplies) {
            return true;
        }
        return capturedBox[0] == liveX && capturedBox[1] == liveY
                && capturedBox[2] == liveWidth && capturedBox[3] == liveHeight;
    }

    /**
     * Whether the live current colour equals a parked group's capture (#5111). A
     * {@code null} capture means the group's format takes no colour at all, which the
     * merge predicates treat as a difference whenever a colour mirror exists, so it
     * never matches here either.
     */
    static boolean colourMatches(float[] captured, float red, float green, float blue, float alpha) {
        if (captured == null) {
            return false;
        }
        return captured[0] == red && captured[1] == green && captured[2] == blue && captured[3] == alpha;
    }

    /**
     * Whether the live texture affine equals a parked group's capture (#5111), in the
     * {@code GroupChange.facet$textureAffineMoved} terms: {@code null} is the identity
     * on either side, so a move to or from the identity is a difference like any other.
     */
    static boolean affineMatches(boolean liveNonIdentity, float[] liveAffine, float[] captured) {
        if (!liveNonIdentity || captured == null) {
            return liveNonIdentity == (captured != null);
        }
        for (int i = 0; i < 6; i++) {
            if (liveAffine[i] != captured[i]) {
                return false;
            }
        }
        return true;
    }

    /**
     * Whether two captured float rows are the same row (#5111): both absent, or equal
     * element by element. Used for the texGen eye rows and the lightmap coordinate
     * pair a parked group carries.
     */
    static boolean capturedRowsMatch(float[] live, float[] captured) {
        if (live == null || captured == null) {
            return live == captured;
        }
        return java.util.Arrays.equals(live, captured);
    }
}
