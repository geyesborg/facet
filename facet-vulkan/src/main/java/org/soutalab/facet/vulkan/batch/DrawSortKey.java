package org.soutalab.facet.vulkan.batch;

/**
 * The 64-bit sort key every deferred immediate draw is filed under (new-architecture design
 * section 2.2, non-terrain submission model). The batcher sorts opaque draws by this key so that
 * draws sharing a pipeline land next to each other and can be issued as one indirect call, while
 * the sequence field keeps the original capture order as the final tiebreak.
 *
 * <p>Bit layout, most significant first so a plain signed {@code long} comparison orders by the
 * fields in priority order: pass (8), pipeline (16), state (8), layer (8), sequence (24). The
 * packed value is XORed with {@link Long#MIN_VALUE} so the unsigned field order is also the
 * signed order even when the pass field uses its top bit.
 *
 * <p>The stage-3 distance key ({@link #quantizeDistanceSquared(double)}) is deliberately not
 * packed into this key: all 64 bits are allocated, and the plan compiler recovers an item's
 * pipeline and state from its key, so no field can be borrowed. The distance rides as a
 * per-item companion ({@link DrawItemStore#distanceKey(int)}) and is folded into the rank by
 * {@link DrawKeyRadixSort#primaryKey(long, boolean, int)} - the key algebra above stays the
 * single definition of item order.
 */
public final class DrawSortKey {

    private DrawSortKey() {
    }

    /**
     * The distance-key value of an item that carries no camera distance: GUI captures and
     * opaque captures. Ordered items with this value keep pure capture order (translucent
     * sorting ruling, Candidate A stage 3: the distance key applies to world-space ordered
     * batches only, GUI excluded).
     */
    public static final int NO_DISTANCE = -1;

    /**
     * The squared-distance span one step of the 16-bit distance key covers. Squared distance
     * is the stage-1 form (the terrain sort ranks sections by squared camera distance), and
     * a span of 4 makes the key's 65535 steps reach a squared distance of 262140 - a camera
     * distance of 512 blocks, past any entity render distance - while near the camera, where
     * translucent order is most visible, one step is a fraction of a block.
     */
    private static final double DISTANCE_STEP_SQUARED = 4.0;

    /**
     * Quantizes a squared camera distance into the 16-bit distance key of Candidate A
     * stage 3: 0 at the camera, growing monotonically with distance, clamped to
     * {@code 0xFFFF}. Non-positive and NaN inputs read as 0 (at the camera). Items whose
     * quantized keys tie fall back to capture sequence in the rank, the stable tiebreak the
     * stage-1 sort keeps for equal distances.
     */
    public static int quantizeDistanceSquared(double distanceSquared) {
        if (!(distanceSquared > 0.0)) {
            return 0;
        }
        int quantized = (int) (distanceSquared / DISTANCE_STEP_SQUARED);
        return quantized > 0xFFFF ? 0xFFFF : quantized;
    }

    /** Packs the five fields into one sortable key. Out-of-range field values are masked. */
    public static long encode(int passId, int pipelineKey, int stateKey, int layer, int sequence) {
        long packed = ((long) (passId & 0xFF) << 56)
                | ((long) (pipelineKey & 0xFFFF) << 40)
                | ((long) (stateKey & 0xFF) << 32)
                | ((long) (layer & 0xFF) << 24)
                | (sequence & 0xFFFFFFL);
        return packed ^ Long.MIN_VALUE;
    }

    public static int passId(long key) {
        return (int) ((key ^ Long.MIN_VALUE) >>> 56) & 0xFF;
    }

    public static int pipelineKey(long key) {
        return (int) ((key ^ Long.MIN_VALUE) >>> 40) & 0xFFFF;
    }

    public static int stateKey(long key) {
        return (int) ((key ^ Long.MIN_VALUE) >>> 32) & 0xFF;
    }

    public static int layer(long key) {
        return (int) ((key ^ Long.MIN_VALUE) >>> 24) & 0xFF;
    }

    public static int sequence(long key) {
        return (int) (key ^ Long.MIN_VALUE) & 0xFFFFFF;
    }
}
