package org.soutalab.facet.vulkan.lane2;

import org.lwjgl.system.MemoryUtil;
import org.soutalab.facet.vulkan.hal.FrameLinearRingAccess;

/**
 * H1 (q-facet-v040-0894): the vanilla Lane 2 fast path.
 *
 * <p>Static finding (NEON-FINALFORM-FPS-CAUSE-2026-12-09, question 4-H1): the Step 4
 * lane2/FrameLinearRing replacement was deleted for the pack side only in spirit - on the
 * vanilla side the 24k-line {@code Lane2ImmediateRecorder} still runs 100% of immediate
 * batches, so the replacement never happened. This class is the independent replacement
 * seat: a finished vanilla batch is appended <em>directly</em> into the frame linear ring
 * as raw vertex bytes plus one row of a struct-of-arrays command list, instead of being
 * walked through the recorder's per-batch state machinery.
 *
 * <p>Command list layout (SoA, no per-command object, no boxing):
 * <ul>
 *   <li>{@code long[] stateKeys} - the caller's packed render-state key for the batch
 *       (pipeline/state identity decided by the caller from the single state table).</li>
 *   <li>{@code int[] offsets} - the batch's byte offset inside its ring slot.</li>
 *   <li>{@code int[] counts} - the batch's vertex count.</li>
 *   <li>{@code int[] formatModes} - {@code formatId | (drawMode << 8) | (stride << 16)}.</li>
 * </ul>
 *
 * <p>Recording is windowed: batches accumulate during the frame and are drained in bulk
 * at the two minimal windows - world end and GUI end - via {@link #markWorldEnd()} /
 * iteration from the last drain cursor. {@link #reset()} starts a new frame's list.
 *
 * <p>Refusal is total and cheap: when the ring slice does not fit, the stride/count
 * arithmetic overflows, or the offset does not fit the SoA row, {@link #append} returns
 * {@code false} having written nothing, and the caller keeps the batch on the existing
 * recorder path. The fast path never grows the ring and never waits.
 *
 * <p>Gated by the {@code facet.vulkan.vanillaLane2FastPath} probe (default off). The
 * switch-over wiring landed with q-facet-v040-0899: {@code Lane2ImmediateRecorder}
 * takes eligible batches at its submit seat, and drains this list at the world end
 * and the GUI end.
 */
public final class VanillaLane2FastPath {

    /** Whether the fast path may take batches at all. Off until a leg verifies the switch-over. */
    public static final boolean ENABLED =
            org.soutalab.facet.core.FacetDebugFlags.probeBool("facet.vulkan.vanillaLane2FastPath");

    private static final int INITIAL_CAPACITY = 256;

    private long[] stateKeys = new long[INITIAL_CAPACITY];
    private int[] offsets = new int[INITIAL_CAPACITY];
    private int[] counts = new int[INITIAL_CAPACITY];
    private int[] formatModes = new int[INITIAL_CAPACITY];

    /** One replayed row: the sink re-offers the row's ring bytes to the draw machinery. */
    @FunctionalInterface
    public interface ReplaySink {
        void replay(long stateKey, long ringAddress, int vertexCount, int stride, int formatId, int drawMode);
    }

    private int size;
    /** Rows below this index belong to the world window; the rest are the GUI window. */
    private int worldEndIndex;
    /** Rows below this index have already been replayed in this frame. */
    private int drainCursor;
    private long appended;
    private long refused;

    /** {@return how many command rows the current frame's list holds}. */
    public int size() {
        return this.size;
    }

    /** {@return the row index at which the world window ended (GUI rows start here)}. */
    public int worldEndIndex() {
        return this.worldEndIndex;
    }

    /** {@return total batches taken since construction}. */
    public long appended() {
        return this.appended;
    }

    /** {@return total batches refused (caller kept them on the recorder path)}. */
    public long refused() {
        return this.refused;
    }

    public long stateKey(int row) {
        return this.stateKeys[row];
    }

    public int offset(int row) {
        return this.offsets[row];
    }

    public int vertexCount(int row) {
        return this.counts[row];
    }

    public int formatId(int row) {
        return this.formatModes[row] & 0xFF;
    }

    public int drawMode(int row) {
        return (this.formatModes[row] >>> 8) & 0xFF;
    }

    public int stride(int row) {
        return this.formatModes[row] >>> 16;
    }

    /** Marks the end of the world window: rows appended so far are world rows. */
    public void markWorldEnd() {
        this.worldEndIndex = this.size;
    }

    /** Starts a new frame: the list empties, the arrays are kept for reuse. */
    public void reset() {
        this.size = 0;
        this.worldEndIndex = 0;
        this.drainCursor = 0;
    }

    /**
     * Replays the world window's rows in bulk: every row appended since the last drain
     * up to {@link #markWorldEnd()}'s mark is handed to {@code sink} in append order,
     * with the row's ring address resolved against {@code ring}/{@code slot}.
     *
     * @return how many rows were replayed
     */
    public int drainWorld(FrameLinearRingAccess ring, int slot, ReplaySink sink) {
        int end = Math.min(this.worldEndIndex, this.size);
        int replayed = drain(ring, slot, sink, end);
        return replayed;
    }

    /**
     * Replays the GUI window's rows (everything past the world window) in bulk and
     * closes the frame: the list resets for the next frame.
     *
     * @return how many rows were replayed
     */
    public int drainGui(FrameLinearRingAccess ring, int slot, ReplaySink sink) {
        int replayed = drain(ring, slot, sink, this.size);
        reset();
        return replayed;
    }

    private int drain(FrameLinearRingAccess ring, int slot, ReplaySink sink, int end) {
        int replayed = 0;
        while (this.drainCursor < end) {
            int row = this.drainCursor++;
            sink.replay(this.stateKeys[row], ring.mappedAddress(slot, this.offsets[row]),
                    this.counts[row], stride(row), formatId(row), drawMode(row));
            replayed++;
        }
        return replayed;
    }

    /**
     * Appends one finished vanilla batch directly into {@code ring}'s {@code slot}.
     *
     * @param stateKey     the caller's packed render-state key for this batch
     * @param sourceAddress host address of the batch's vertex bytes (caller's scratch;
     *                      copied synchronously, so the caller may reuse it at once)
     * @return {@code true} when the batch was taken (bytes in the ring, one SoA row
     *         appended); {@code false} when it was refused and nothing was written
     */
    public boolean append(FrameLinearRingAccess ring, int slot, long stateKey,
                          long sourceAddress, int vertexCount, int stride,
                          int formatId, int drawMode) {
        if (ring == null || sourceAddress == 0L || vertexCount <= 0 || stride <= 0
                || formatId < 0 || formatId > 0xFF || drawMode < 0 || drawMode > 0xFF
                || stride > 0xFFFF) {
            this.refused++;
            return false;
        }
        long bytes = (long) vertexCount * (long) stride;
        long offset = ring.alloc(slot, bytes, 16L);
        if (offset < 0L || offset > Integer.MAX_VALUE) {
            this.refused++;
            return false;
        }
        MemoryUtil.memCopy(sourceAddress, ring.mappedAddress(slot, offset), bytes);
        ensureCapacity(this.size + 1);
        int row = this.size++;
        this.stateKeys[row] = stateKey;
        this.offsets[row] = (int) offset;
        this.counts[row] = vertexCount;
        this.formatModes[row] = formatId | (drawMode << 8) | (stride << 16);
        this.appended++;
        return true;
    }

    private void ensureCapacity(int needed) {
        if (needed <= this.stateKeys.length) {
            return;
        }
        int capacity = this.stateKeys.length;
        while (capacity < needed) {
            capacity <<= 1;
        }
        long[] newKeys = new long[capacity];
        int[] newOffsets = new int[capacity];
        int[] newCounts = new int[capacity];
        int[] newModes = new int[capacity];
        System.arraycopy(this.stateKeys, 0, newKeys, 0, this.size);
        System.arraycopy(this.offsets, 0, newOffsets, 0, this.size);
        System.arraycopy(this.counts, 0, newCounts, 0, this.size);
        System.arraycopy(this.formatModes, 0, newModes, 0, this.size);
        this.stateKeys = newKeys;
        this.offsets = newOffsets;
        this.counts = newCounts;
        this.formatModes = newModes;
    }
}
