package org.soutalab.facet.vulkan.hud;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * The measured-time split of one cached HUD redraw into passes.
 * <p>
 * Gnetum's arrangement - "redraw one HUD pass per frame, keep the finished image in front/back faces" -
 * is what keeps a heavy HUD off the frame's tail, but its pass boundaries are fixed by the mod (three
 * passes, rotated at a fixed 60 HUD FPS). The item-312 census showed that the HUD's cost in this engine
 * is not spread evenly over those three buckets: {@code leg-hud312} measured 575 groups in 300 frames with
 * zero of a fixed three-bucket rotation's assumptions holding, and the 2026-11-18 judgment rejected the
 * blind rotation outright. What is true and stable instead is the cost of the groups themselves: the
 * census' flush fit gives nanoseconds per group, and the group sequence's cheap and expensive stretches
 * sit where the mod's own drawing puts them.
 * <p>
 * So the boundaries are computed, not declared: the caller passes the per-group cost the last cycle
 * measured, and the partition closes a pass when adding the next group would exceed the frame's redraw
 * budget. The first cycle has no measurements, so every group costs the passed fallback (the census'
 * fitted slope, or a constant when even that is absent) and the partition is even - it is then replaced by
 * the measured one on the next cycle, which is the whole point of measuring.
 * <p>
 * Two invariants the contract test pins, because both are easy to lose while tuning:
 * <ul>
 *   <li>the partition is a cover: the ranges are contiguous, start at 0, end at the group count, and the
 *       concatenation of their sizes is the count - a cycle that skips a group would leave that group out
 *       of the cached image until the next tick refresh, which is a visible stale hole;</li>
 *   <li>a pass never exceeds {@code maxPasses}, and the last pass absorbs the remainder rather than being
 *       dropped - the cap exists to bound the cycle's length in frames, not to discard work.</li>
 * </ul>
 */
public final class HudPassPartition {

    private HudPassPartition() {
    }

    /** One pass: a half-open range of group ordinals inside one cached HUD redraw. */
    public record Range(int startInclusive, int endExclusive) {

        public Range {
            if (startInclusive < 0 || endExclusive < startInclusive) {
                throw new IllegalArgumentException("range " + startInclusive + ".." + endExclusive);
            }
        }

        public int size() {
            return this.endExclusive - this.startInclusive;
        }

        public boolean contains(int ordinal) {
            return ordinal >= this.startInclusive && ordinal < this.endExclusive;
        }

        public boolean isEmpty() {
            return this.endExclusive == this.startInclusive;
        }
    }

    /**
     * {@return the passes one redraw is split into}.
     *
     * @param groupCount          how many groups the redraw's group sequence holds; &lt;= 0 yields no pass
     * @param observedGroupNanos  per-group cost the previous cycle measured, indexed by ordinal; may be
     *                            null, shorter than {@code groupCount}, or hold non-positive entries
     * @param fallbackGroupNanos  the cost of a group no measurement covers; must be &gt; 0
     * @param budgetNanos         the redraw budget of one frame's pass; &lt;= 0 means "no budget" and
     *                            yields a single pass (a caller that has not configured a budget must not
     *                            silently get the slowest possible split)
     * @param maxPasses           the cap on passes per cycle; &lt; 1 is read as 1
     */
    public static List<Range> partition(int groupCount, long[] observedGroupNanos, long fallbackGroupNanos,
                                        long budgetNanos, int maxPasses) {
        if (groupCount <= 0) {
            return Collections.emptyList();
        }
        int cap = Math.max(1, Math.min(maxPasses, groupCount));
        long fallback = Math.max(1L, fallbackGroupNanos);
        if (budgetNanos <= 0L) {
            return List.of(new Range(0, groupCount));
        }
        List<Range> ranges = new ArrayList<>(cap);
        int start = 0;
        long passNanos = 0L;
        for (int i = 0; i < groupCount; i++) {
            long cost = groupCost(i, observedGroupNanos, fallback);
            // The budget check runs before the add so a group that alone exceeds the budget still gets a
            // pass of its own rather than an empty one, and a pass is closed only when the next group would
            // push it over. Compare against the remaining budget instead of adding: passNanos + cost wraps
            // negative for costs near Long.MAX_VALUE, which would keep an over-budget pass open.
            if (i > start && cost > budgetNanos - Math.min(passNanos, budgetNanos)
                    && ranges.size() < cap - 1) {
                ranges.add(new Range(start, i));
                start = i;
                passNanos = 0L;
            }
            passNanos = cost >= Long.MAX_VALUE - passNanos ? Long.MAX_VALUE : passNanos + cost;
        }
        ranges.add(new Range(start, groupCount));
        // Frozen snapshot, like the empty and single-pass returns above:
        // HudScheduler stores this list and indexes it across the cycle's
        // frames while also handing it out from partition(), so a holder
        // clearing or reordering it mid-cycle would desync the passes
        // beginFrame/completePass walk (and the flip) from the cover that
        // was planned. The copy is once per cycle plan, not per frame.
        return List.copyOf(ranges);
    }

    /** {@return the measured cost of one ordinal, or the fallback when no positive measurement covers it}. */
    public static long groupCost(int ordinal, long[] observedGroupNanos, long fallbackGroupNanos) {
        if (observedGroupNanos != null && ordinal >= 0 && ordinal < observedGroupNanos.length) {
            long observed = observedGroupNanos[ordinal];
            if (observed > 0L) {
                return observed;
            }
        }
        return Math.max(1L, fallbackGroupNanos);
    }

    /** {@return the pass holding {@code ordinal}, or -1 when the partition does not cover it}. */
    public static int passOf(List<Range> ranges, int ordinal) {
        for (int i = 0; i < ranges.size(); i++) {
            if (ranges.get(i).contains(ordinal)) {
                return i;
            }
        }
        return -1;
    }

    /** {@return the pass count the ranges add up to, for the census line}. */
    public static int groupCover(List<Range> ranges) {
        int covered = 0;
        for (Range range : ranges) {
            covered += range.size();
        }
        return covered;
    }
}
