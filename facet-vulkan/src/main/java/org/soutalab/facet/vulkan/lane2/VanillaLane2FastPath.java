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
 *
 * <p>H1 main implementation (direct issuance): a taken batch may carry a
 * {@link StateSnapshot} - the full offer-time capture of the state the batch was
 * offered under, taken by the recorder at the submit seat in the same moment the
 * group path would have captured it into a group. The executor at the drain seat
 * builds the draw from the snapshot alone and never re-reads the live state
 * mirrors, so two batches offered under different GL states inside one window
 * keep their own states however the live state moved between them (the defect
 * the re-offer replay carried: it rebuilt state from the mirrors at replay time).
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
    private StateSnapshot[] snapshots = new StateSnapshot[INITIAL_CAPACITY];

    /**
     * The offer-time capture of everything the executor needs to build one row's
     * draw without touching the live state mirrors: the recorder's own pipeline
     * state key and decoded state array, the sampled texture and the wrapper it
     * resolved to at offer time, the two matrices, and the per-group captures the
     * group path stamps at group open (fog, texture matrix, group colour, scissor,
     * polygon offset, lighting payload, light-map coordinates, blend factors,
     * point size, line width, target and viewport identity, the pre-transformed
     * flag and the clip depth mode in force when the batch was offered).
     *
     * <p>All array fields are the snapshot's own copies, taken at offer time; the
     * producer must not mutate them afterwards. Two snapshots are never shared
     * between rows: a row's state is its own, which is the whole point.
     */
    public static final class StateSnapshot {
        public final long stateKey;
        public final int[] state;
        public final int texture;
        public final org.soutalab.facet.vulkan.VulkanGlTexture textureImage;
        public final float[] projection;
        public final float[] modelView;
        /** The live model view at offer time when {@link #preTransformed} (the group
         *  carries identity; this matrix is baked into the vertices on append). */
        public final float[] bakeModelView;
        public final int clipDepthMode;
        public final float[] fog;
        public final float[] texMatrix;
        public final float[] color;
        public final float[] combineColor;
        public final float[] unit1Tint;
        public final float[] lightParams;
        public final long lightGeneration;
        public final float[] lightmapCoords;
        public final int[] scissorBox;
        public final boolean scissorEnabled;
        public final boolean polygonOffsetEnabled;
        public final float polygonOffsetFactor;
        public final float polygonOffsetUnits;
        public final int blendSrc;
        public final int blendDst;
        public final float blendColorR;
        public final float blendColorG;
        public final float blendColorB;
        public final float blendColorA;
        /** The GL stencil state the batch was offered under (#1822), beside the blend colour. */
        public final org.soutalab.facet.vulkan.Lane2StencilState stencil;
        /** The GL depth range the batch was offered under (#1822), clamped to [0,1] by the ledger. */
        public final float depthRangeNear;
        public final float depthRangeFar;
        public final float pointSize;
        public final float lineWidth;
        public final long target;
        public final long viewportKey;
        public final int[] viewportValues;
        public final boolean preTransformed;

        public StateSnapshot(long stateKey, int[] state, int texture,
                org.soutalab.facet.vulkan.VulkanGlTexture textureImage,
                float[] projection, float[] modelView, float[] bakeModelView, int clipDepthMode,
                float[] fog, float[] texMatrix, float[] color, float[] combineColor,
                float[] unit1Tint, float[] lightParams, long lightGeneration,
                float[] lightmapCoords, int[] scissorBox, boolean scissorEnabled,
                boolean polygonOffsetEnabled, float polygonOffsetFactor, float polygonOffsetUnits,
                int blendSrc, int blendDst, float blendColorR, float blendColorG,
                float blendColorB, float blendColorA, float pointSize, float lineWidth,
                long target, long viewportKey, int[] viewportValues, boolean preTransformed) {
            this(stateKey, state, texture, textureImage, projection, modelView, bakeModelView, clipDepthMode,
                    fog, texMatrix, color, combineColor, unit1Tint, lightParams, lightGeneration,
                    lightmapCoords, scissorBox, scissorEnabled,
                    polygonOffsetEnabled, polygonOffsetFactor, polygonOffsetUnits,
                    blendSrc, blendDst, blendColorR, blendColorG, blendColorB, blendColorA,
                    org.soutalab.facet.vulkan.Lane2StencilState.DISABLED, pointSize, lineWidth,
                    target, viewportKey, viewportValues, preTransformed);
        }

        /** The stencil form; the one above is a stencil-off capture (#1822), this one a GL-initial [0,1] depth range. */
        public StateSnapshot(long stateKey, int[] state, int texture,
                org.soutalab.facet.vulkan.VulkanGlTexture textureImage,
                float[] projection, float[] modelView, float[] bakeModelView, int clipDepthMode,
                float[] fog, float[] texMatrix, float[] color, float[] combineColor,
                float[] unit1Tint, float[] lightParams, long lightGeneration,
                float[] lightmapCoords, int[] scissorBox, boolean scissorEnabled,
                boolean polygonOffsetEnabled, float polygonOffsetFactor, float polygonOffsetUnits,
                int blendSrc, int blendDst, float blendColorR, float blendColorG,
                float blendColorB, float blendColorA,
                org.soutalab.facet.vulkan.Lane2StencilState stencil, float pointSize, float lineWidth,
                long target, long viewportKey, int[] viewportValues, boolean preTransformed) {
            this(stateKey, state, texture, textureImage, projection, modelView, bakeModelView, clipDepthMode,
                    fog, texMatrix, color, combineColor, unit1Tint, lightParams, lightGeneration,
                    lightmapCoords, scissorBox, scissorEnabled,
                    polygonOffsetEnabled, polygonOffsetFactor, polygonOffsetUnits,
                    blendSrc, blendDst, blendColorR, blendColorG, blendColorB, blendColorA,
                    stencil, 0.0f, 1.0f, pointSize, lineWidth,
                    target, viewportKey, viewportValues, preTransformed);
        }

        /** The full form, with the depth range (#1822) beside the stencil state. */
        public StateSnapshot(long stateKey, int[] state, int texture,
                org.soutalab.facet.vulkan.VulkanGlTexture textureImage,
                float[] projection, float[] modelView, float[] bakeModelView, int clipDepthMode,
                float[] fog, float[] texMatrix, float[] color, float[] combineColor,
                float[] unit1Tint, float[] lightParams, long lightGeneration,
                float[] lightmapCoords, int[] scissorBox, boolean scissorEnabled,
                boolean polygonOffsetEnabled, float polygonOffsetFactor, float polygonOffsetUnits,
                int blendSrc, int blendDst, float blendColorR, float blendColorG,
                float blendColorB, float blendColorA,
                org.soutalab.facet.vulkan.Lane2StencilState stencil,
                float depthRangeNear, float depthRangeFar, float pointSize, float lineWidth,
                long target, long viewportKey, int[] viewportValues, boolean preTransformed) {
            this.stateKey = stateKey;
            this.state = state;
            this.texture = texture;
            this.textureImage = textureImage;
            this.projection = projection;
            this.modelView = modelView;
            this.bakeModelView = bakeModelView;
            this.clipDepthMode = clipDepthMode;
            this.fog = fog;
            this.texMatrix = texMatrix;
            this.color = color;
            this.combineColor = combineColor;
            this.unit1Tint = unit1Tint;
            this.lightParams = lightParams;
            this.lightGeneration = lightGeneration;
            this.lightmapCoords = lightmapCoords;
            this.scissorBox = scissorBox;
            this.scissorEnabled = scissorEnabled;
            this.polygonOffsetEnabled = polygonOffsetEnabled;
            this.polygonOffsetFactor = polygonOffsetFactor;
            this.polygonOffsetUnits = polygonOffsetUnits;
            this.blendSrc = blendSrc;
            this.blendDst = blendDst;
            this.blendColorR = blendColorR;
            this.blendColorG = blendColorG;
            this.blendColorB = blendColorB;
            this.blendColorA = blendColorA;
            this.stencil = stencil;
            this.depthRangeNear = depthRangeNear;
            this.depthRangeFar = depthRangeFar;
            this.pointSize = pointSize;
            this.lineWidth = lineWidth;
            this.target = target;
            this.viewportKey = viewportKey;
            this.viewportValues = viewportValues;
            this.preTransformed = preTransformed;
        }
    }

    /** One replayed row: the sink re-offers the row's ring bytes to the draw machinery. */
    @FunctionalInterface
    public interface ReplaySink {
        void replay(long stateKey, long ringAddress, int vertexCount, int stride, int formatId, int drawMode);
    }

    /**
     * One row handed to the direct executor: the row index (for the SoA columns and
     * {@link #snapshot(int)}) and the row's resolved ring address. The executor
     * builds the draw from the row's own snapshot; it does not re-offer the batch
     * to the recorder's submit funnel.
     */
    @FunctionalInterface
    public interface RowSink {
        void accept(int row, long ringAddress);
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

    /** {@return the row's offer-time state snapshot, or {@code null} when the row carries none}. */
    public StateSnapshot snapshot(int row) {
        return this.snapshots[row];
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
        // Snapshots name texture wrappers; a frame's list must not retain them into
        // the next frame, so the references go with the reset.
        java.util.Arrays.fill(this.snapshots, 0, this.size, null);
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
     * Hands the world window's rows to the direct executor, in append order.
     *
     * @return how many rows were handed over
     */
    public int drainWorldRows(FrameLinearRingAccess ring, int slot, RowSink sink) {
        int end = Math.min(this.worldEndIndex, this.size);
        return drainRows(ring, slot, sink, end);
    }

    /**
     * Hands the GUI window's rows (everything past the world window) to the direct
     * executor and closes the frame: the list resets for the next frame.
     *
     * @return how many rows were handed over
     */
    public int drainGuiRows(FrameLinearRingAccess ring, int slot, RowSink sink) {
        int handed = drainRows(ring, slot, sink, this.size);
        reset();
        return handed;
    }

    private int drainRows(FrameLinearRingAccess ring, int slot, RowSink sink, int end) {
        int handed = 0;
        while (this.drainCursor < end) {
            int row = this.drainCursor++;
            sink.accept(row, ring.mappedAddress(slot, this.offsets[row]));
            handed++;
        }
        return handed;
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
        return append(ring, slot, stateKey, sourceAddress, vertexCount, stride,
                formatId, drawMode, null);
    }

    /**
     * Appends one finished vanilla batch together with its offer-time
     * {@link StateSnapshot}. The snapshot is stored by reference and must not be
     * mutated by the caller afterwards.
     */
    public boolean append(FrameLinearRingAccess ring, int slot, long stateKey,
                          long sourceAddress, int vertexCount, int stride,
                          int formatId, int drawMode, StateSnapshot snapshot) {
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
        this.snapshots[row] = snapshot;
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
        StateSnapshot[] newSnapshots = new StateSnapshot[capacity];
        System.arraycopy(this.stateKeys, 0, newKeys, 0, this.size);
        System.arraycopy(this.offsets, 0, newOffsets, 0, this.size);
        System.arraycopy(this.counts, 0, newCounts, 0, this.size);
        System.arraycopy(this.formatModes, 0, newModes, 0, this.size);
        System.arraycopy(this.snapshots, 0, newSnapshots, 0, this.size);
        this.stateKeys = newKeys;
        this.offsets = newOffsets;
        this.counts = newCounts;
        this.formatModes = newModes;
        this.snapshots = newSnapshots;
    }
}
