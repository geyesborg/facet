package org.soutalab.facet.vulkan.hud;

/**
 * The cache layer's own read of a HUD group's captured state.
 * <p>
 * The item-312 census ({@code HudP0Census}) already classifies the groups a {@code gui} bracket closes,
 * so why a second classifier? Because the two answer different questions and must not be allowed to
 * drift apart silently. The census is a measurement: it counts every exclusion so a leg can read the
 * population. This class is the gate: a group the cache may not reproduce has to be recognised at the
 * close site, before the group is queued, and the recognition rules are the design's - not the census'
 * wording of them. Keeping the rules in one place that both sides can be tested against is what the
 * contract test pins: it feeds the same state arrays to both and fails when they disagree.
 * <p>
 * The rules are the ruling's §2.2.2 exclusion set, in the precedence the census established:
 * <ol>
 *   <li>depth test or depth write: a cached layer cannot test against a depth buffer it does not own
 *       (the census' E2, and the reason {@code leg-hud312} measured 0/575 cacheable - the hotbar's 3D
 *       items draw with depth on);</li>
 *   <li>an RGB write mask that is not full: a group that leaves channels untouched composites by
 *       overwrite, which a premultiplied layer cannot reproduce (E3);</li>
 *   <li>a target that is not the game's main framebuffer identity, or a group sampling a published
 *       framebuffer colour texture: the cache cannot prove an image it does not own did not move
 *       under the group (E4/E5);</li>
 *   <li>a blend that is neither the over class nor off: destination-reading blends (subtract,
 *       reverse-subtract, {@code DST_COLOR}, {@code ONE_MINUS_DST_COLOR}, additive) depend on what is
 *       already in the image, so in a cached layer they would read the cache's own transparent
 *       background instead of the world - the design's "dangerous blend" auto-demotion (§2.2.2).</li>
 * </ol>
 * Blend off is cacheable as a <em>replace</em> group: its composite overwrites, so the design gives it
 * its own run (F1) and, on the GPU side, an alpha-forced variant whose source alpha is constant 1.0 so a
 * partially transparent replace draw does not punch a hole through the cache into the world.
 */
public final class HudGroupClass {

    /** What the cache may do with one group. */
    public enum Category {
        /** Blend on with the over factors: composites correctly through the premultiplied layer. */
        OVER,
        /** Blend off: cacheable, but needs its own run and the alpha-forced pipeline variant. */
        REPLACE,
        /** Depth test or write: live. */
        DEPTH,
        /** Partial colour write mask: live. */
        MASK,
        /** Not the main framebuffer target, or samples a published target colour: live. */
        TARGET,
        /** A blend that reads the destination: live, and a demotion trigger. */
        BLEND,
        /** No captured state (a group closed before the state array was captured): live. */
        NO_STATE;

        public boolean cacheable() {
            return this == OVER || this == REPLACE;
        }
    }

    // The captured state stores Vulkan codes; named here so the reads below are readable.
    static final int VK_BLEND_FACTOR_ZERO = 0;
    static final int VK_BLEND_FACTOR_ONE = 1;
    static final int VK_BLEND_FACTOR_SRC_COLOR = 2;
    static final int VK_BLEND_FACTOR_ONE_MINUS_SRC_COLOR = 3;
    static final int VK_BLEND_FACTOR_DST_COLOR = 4;
    static final int VK_BLEND_FACTOR_ONE_MINUS_DST_COLOR = 5;
    static final int VK_BLEND_FACTOR_SRC_ALPHA = 6;
    static final int VK_BLEND_FACTOR_ONE_MINUS_SRC_ALPHA = 7;
    static final int VK_BLEND_OP_ADD = 0;
    static final int VK_BLEND_OP_REVERSE_SUBTRACT = 2;

    /** The blend factors the premultiplied composite uses: {@code src = ONE, dst = ONE_MINUS_SRC_ALPHA}. */
    public static final int COMPOSITE_SRC_FACTOR = VK_BLEND_FACTOR_ONE;
    public static final int COMPOSITE_DST_FACTOR = VK_BLEND_FACTOR_ONE_MINUS_SRC_ALPHA;

    /**
     * The fixed-pipeline budget the cache adds, as the ruling's K5 counts it: one premultiplied composite
     * pipeline plus the alpha-forced replace variants for the five GUI formats the cache can draw. Pinned
     * here so the contract test can check the arithmetic against the pipeline table's own count instead of
     * a number in prose.
     */
    public static final int ADDED_PIPELINES = 1 + 5;

    private HudGroupClass() {
    }

    /**
     * Classifies one group.
     *
     * @param state                 the captured state array ({@code blend, srcColor, dstColor, depthTest,
     *                              depthWrite, cull, alphaRefBits, depthFunc, lighting, srcAlpha,
     *                              dstAlpha, colorWriteMask, colorOp, alphaOp, alphaFuncGl, envCombine})
     * @param mainTarget            whether the group's target is the game's main framebuffer identity
     * @param samplesPublishedTarget whether the group samples an image the frame path published
     */
    /**
     * {@return whether {@link #classify} can actually inspect {@code samplesPublishedTarget}} for this
     * state and target, letting callers skip the published-texture lookup on {@code NO_STATE},
     * {@code DEPTH}, {@code MASK}, and non-main {@code TARGET} groups with identical output.
     */
    public static boolean needsPublishedTargetCheck(int[] state, boolean mainTarget) {
        return mainTarget
                && state != null
                && state.length >= 15
                && state[3] == 0
                && state[4] == 0
                && (state[11] & 0x7) == 0x7;
    }

    public static Category classify(int[] state, boolean mainTarget, boolean samplesPublishedTarget) {
        if (state == null || state.length < 15) {
            return Category.NO_STATE;
        }
        if (state[3] != 0 || state[4] != 0) {
            return Category.DEPTH;
        }
        if ((state[11] & 0x7) != 0x7) {
            return Category.MASK;
        }
        if (!mainTarget || samplesPublishedTarget) {
            return Category.TARGET;
        }
        if (state[0] == 0) {
            return Category.REPLACE;
        }
        if (isOver(state)) {
            return Category.OVER;
        }
        return Category.BLEND;
    }

    /** {@return whether the state is the over class: {@code SRC_ALPHA/ONE_MINUS_SRC_ALPHA}, ADD}. */
    public static boolean isOver(int[] state) {
        if (state == null || state.length < 15 || state[0] == 0) {
            return false;
        }
        if (state[1] != VK_BLEND_FACTOR_SRC_ALPHA || state[2] != VK_BLEND_FACTOR_ONE_MINUS_SRC_ALPHA) {
            return false;
        }
        if (state[12] != VK_BLEND_OP_ADD || state[13] != VK_BLEND_OP_ADD) {
            return false;
        }
        boolean alphaOneZero = state[9] == VK_BLEND_FACTOR_ONE && state[10] == VK_BLEND_FACTOR_ZERO;
        boolean alphaLegacy = state[9] == VK_BLEND_FACTOR_ONE
                && state[10] == VK_BLEND_FACTOR_ONE_MINUS_SRC_ALPHA;
        return alphaOneZero || alphaLegacy;
    }

    /**
     * {@return whether the state reads the destination, which the design demotes to live rather than
     * trying to reproduce it inside the cache}.
     * <p>
     * The set is the ruling's {@code DST_COLOR}, {@code ONE_MINUS_DST_COLOR}, {@code SRC_COLOR},
     * {@code ONE_MINUS_SRC_COLOR} and additive {@code (ONE, ONE)}, extended by the blend equations that
     * subtract the destination ({@code REVERSE_SUBTRACT}). A demotion is a correctness decision, so it
     * errs towards live: a factor this method does not name but which is not one of the over class' own
     * factors is already classified {@link Category#BLEND} and never cached.
     */
    public static boolean readsDestination(int[] state) {
        if (state == null || state.length < 15 || state[0] == 0) {
            return false;
        }
        if (state[12] != VK_BLEND_OP_ADD || state[13] != VK_BLEND_OP_ADD) {
            return true;
        }
        int srcColor = state[1];
        int dstColor = state[2];
        int srcAlpha = state[9];
        int dstAlpha = state[10];
        if (readsDestinationFactor(srcColor) || readsDestinationFactor(dstColor)
                || readsDestinationFactor(srcAlpha) || readsDestinationFactor(dstAlpha)) {
            return true;
        }
        // Additive: one, one - the destination always contributes, so there is nothing to reproduce.
        return srcColor == VK_BLEND_FACTOR_ONE && dstColor == VK_BLEND_FACTOR_ONE;
    }

    private static boolean readsDestinationFactor(int factor) {
        return factor == VK_BLEND_FACTOR_DST_COLOR
                || factor == VK_BLEND_FACTOR_ONE_MINUS_DST_COLOR
                || factor == VK_BLEND_FACTOR_SRC_COLOR
                || factor == VK_BLEND_FACTOR_ONE_MINUS_SRC_COLOR;
    }

    /** {@return a short name for the census line}. */
    public static String name(Category category) {
        return switch (category) {
            case OVER -> "over";
            case REPLACE -> "replace";
            case DEPTH -> "depth";
            case MASK -> "mask";
            case TARGET -> "target";
            case BLEND -> "blend";
            case NO_STATE -> "no-state";
        };
    }

    /** {@return the over-class blend pair the cached layer is laid down with, as a readable fact}. */
    public static String compositeBlendSummary() {
        return "srcFactor=ONE dstFactor=ONE_MINUS_SRC_ALPHA (premultiplied over)";
    }
}
