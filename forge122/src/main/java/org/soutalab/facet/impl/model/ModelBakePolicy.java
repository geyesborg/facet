package org.soutalab.facet.impl.model;

/**
 * The #429 section 6 disposal, as executable conditions: the two entries the request did
 * <em>not</em> authorise unconditionally - 6b parallel bake and 6c quad dedup - are only
 * permitted behind their measurement conditions, and this class is the one place that
 * answers "permitted?".
 *
 * <p>Why a gate instead of just leaving the features off: the request's own wording is
 * "parallel bake only as an opt-in when the entry measurement shows the bake dominates"
 * and "dedup only when the census shows the quantity matters". A comment cannot enforce
 * that; a permission function can, and its contract test pins the matrix so a later leg
 * cannot flip either feature on by declaring dominance without the measurement.
 *
 * <p>The measurement itself is the existing {@code -Dfacet.modelPhaseReport=true} instrument
 * ({@link ModelPhaseTrace}): it already brackets the bake phase inside the whole model
 * reload, so its numbers are the entry measurement - no second instrument is introduced.
 * The quad-level census is emitted by the face-table build
 * ({@code ForgeBlockFaceData}, {@link #censusLine}).
 *
 * <p>Nothing here activates anything: {@link #parallelBakePermitted} and
 * {@link #quadDedupPermitted} are consulted by the code that would implement the feature,
 * and both are false until an operator has run the measurement on a target pack and
 * declared the confirmation property. When no measurement exists the share is zero and the
 * answer stays false - the default is the safe side, never the feature.
 */
public final class ModelBakePolicy {

    private ModelBakePolicy() {
    }

    /**
     * The bake-phase share of the whole model reload at or above which parallelising the
     * bake could pay for its thread-safety risk (entry measurement, #429 section 6b).
     * A quarter of the reload is already a dominating phase; below it the risk is not
     * worth taking for a mod-baker contract that 1.12.2 never guaranteed.
     */
    public static final double PARALLEL_BAKE_MIN_SHARE = 0.25;

    /**
     * The duplicate share of the pooled baked-model quads at or above which the dedup (6c)
     * is worth its extra indirection. Below this the duplicates are noise and the entry is
     * dropped rather than implemented (#429 section 6c: "if the quantity is below noise, 6c
     * is discarded too").
     */
    public static final double QUAD_DEDUP_MIN_RATE = 0.05;

    /**
     * {@code -Dfacet.debug.probes=modelParallelBake=true}: the operator wants the parallel bake.
     * Read through {@link org.soutalab.facet.core.FacetDebugFlags#probeBool} - the consolidated
     * probe switch - so the gate adds no new direct {@code -Dfacet.*} property (the minimal-set
     * gate in {@code FacetDebugFlagsContractTest}) and inherits the one boolean grammar.
     */
    public static boolean parallelBakeOptIn() {
        return org.soutalab.facet.core.FacetDebugFlags.probeBool("modelParallelBake");
    }

    /**
     * {@code -Dfacet.debug.probes=modelBakeDominanceConfirmed=true}: an operator has read the
     * entry measurement on a target pack and confirmed the bake phase dominates. Declared
     * separately from the wish so that "I want it" and "it is justified" are two facts.
     */
    public static boolean bakeDominanceConfirmed() {
        return org.soutalab.facet.core.FacetDebugFlags.probeBool("modelBakeDominanceConfirmed");
    }

    /** {@code -Dfacet.debug.probes=modelQuadDedup=true}: the operator wants the quad dedup. */
    public static boolean quadDedupOptIn() {
        return org.soutalab.facet.core.FacetDebugFlags.probeBool("modelQuadDedup");
    }

    /**
     * {@code -Dfacet.debug.probes=modelQuadCensusConfirmed=true}: the census ran on the target
     * pack and its duplicate rate justifies the dedup.
     */
    public static boolean quadCensusConfirmed() {
        return org.soutalab.facet.core.FacetDebugFlags.probeBool("modelQuadCensusConfirmed");
    }

    /** The bake phase's share of the whole model reload; 0 when either side is unmeasured. */
    public static double bakeShare(long bakeNanos, long totalNanos) {
        if (bakeNanos <= 0L || totalNanos <= 0L) {
            return 0.0;
        }
        return Math.min(1.0, bakeNanos / (double) totalNanos);
    }

    /**
     * Whether a parallel bake may be enabled now: the operator's opt-in, the dominance
     * declaration, <em>and</em> a measured share at or above
     * {@link #PARALLEL_BAKE_MIN_SHARE}. A missing measurement is a zero share, so the
     * answer is false - "no census, no feature".
     */
    public static boolean parallelBakePermitted(long bakeNanos, long totalNanos) {
        return parallelBakeOptIn() && bakeDominanceConfirmed()
                && bakeShare(bakeNanos, totalNanos) >= PARALLEL_BAKE_MIN_SHARE;
    }

    /** The duplicate share of the pool; 0 when the pool is empty. */
    public static double quadDuplicateRate(long totalQuads, long duplicateQuads) {
        if (totalQuads <= 0L || duplicateQuads <= 0L) {
            return 0.0;
        }
        return Math.min(1.0, duplicateQuads / (double) totalQuads);
    }

    /**
     * Whether the quad dedup (6c) may be enabled now: the operator's opt-in, the census
     * confirmation, <em>and</em> a measured duplicate rate at or above
     * {@link #QUAD_DEDUP_MIN_RATE}.
     */
    public static boolean quadDedupPermitted(long totalQuads, long duplicateQuads) {
        return quadDedupOptIn() && quadCensusConfirmed()
                && quadDuplicateRate(totalQuads, duplicateQuads) >= QUAD_DEDUP_MIN_RATE;
    }

    /**
     * The one census line of a face-table build: the pooled quad total, the signed-duplicate
     * count the #429 section 10 mask found, both rates, the entry-measurement share of the
     * last model reload, and the two gate verdicts with the reason they are off. Printed once
     * per table build so every leg log carries the numbers both conditional entries need.
     */
    public static String censusLine(long totalQuads, long duplicateQuads,
                                    long bakeNanos, long totalNanos) {
        double share = bakeShare(bakeNanos, totalNanos);
        double rate = quadDuplicateRate(totalQuads, duplicateQuads);
        return "[Facet] FACET_BAKE_CENSUS totalQuads=" + totalQuads
                + " duplicateQuads=" + duplicateQuads
                + " duplicateRate=" + format(rate)
                + " bakeMs=" + (bakeNanos / 1_000_000L)
                + " modelMs=" + (totalNanos / 1_000_000L)
                + " bakeShare=" + format(share)
                + " parallelBake=" + verdict(parallelBakePermitted(bakeNanos, totalNanos),
                        share < PARALLEL_BAKE_MIN_SHARE ? "bake-share-below-threshold"
                                : !parallelBakeOptIn() ? "not-opted-in"
                                        : "dominance-not-confirmed")
                + " quadDedup=" + verdict(quadDedupPermitted(totalQuads, duplicateQuads),
                        rate < QUAD_DEDUP_MIN_RATE ? "duplicate-rate-below-threshold"
                                : !quadDedupOptIn() ? "not-opted-in"
                                        : "census-not-confirmed");
    }

    private static String verdict(boolean permitted, String offReason) {
        return permitted ? "permitted" : "off:" + offReason;
    }

    private static String format(double value) {
        return String.format(java.util.Locale.ROOT, "%.3f", value);
    }
}
