/*
 * Lane 2 immediate-mode backend for Facet (LGPL-3.0).
 */
package org.soutalab.facet.vulkan.lane2;

/**
 * The vanilla accept path's linear command ring (final-form Step 4,
 * NEON-FINALFORM-2026-12-08, VANILLA_DIRECT half): while the
 * {@code facet.lane2.linearRing} probe is on, every batch the accept path takes
 * appends one command to this ring - its 64-bit state key, its span in the
 * frame's virtual linear byte stream, and its format / draw mode / vertex
 * count - into flat SoA arrays. No command object is allocated per batch and
 * nothing is boxed; the arrays grow by doubling and are reused across frames.
 *
 * <p>The ring's window model is the final form's two-window shape: the world
 * window closes at the world pass' end ({@link #markWorldEnd()}), the GUI
 * window at the frame boundary ({@link #markGuiEnd()}). The marks are command
 * indices, so the world window is {@code [0, worldEnd)}, the GUI window is
 * {@code [worldEnd, guiEnd)}, and anything appended after the GUI mark belongs
 * to the frame's tail. The marks record the <em>first</em> call per frame -
 * the boundary seats run once a frame, and a repeated mark must not move a
 * window that was already closed. The actual command-buffer recording still
 * runs through the group path in this step; the ring is the accept side's
 * command stream the later steps consume, and its counters are how a leg reads
 * what the accept path took without the group machinery's own tallies. Since
 * the final-form integration, the append seat keys each command from
 * {@link RenderStateTable} itself while the single table is authoritative
 * (its canonical-order {@code stateHash()}), so the stream is keyed by the
 * state SSOT the record phase resolves from; with the table probe off, the
 * offer path's legacy signature key is used, as in this step's first form.
 *
 * <p>The byte offsets are stream offsets, not arena addresses: command
 * {@code i}'s span starts where command {@code i - 1}'s ended, so the stream
 * is the frame's accepted vertex bytes laid end to end in accept order - the
 * same order the open group's mesh receives them.
 *
 * <p>A ring frame is the boundary-to-boundary interval (the recorder's
 * {@code facet$frameBoundary} hinge), not the coordinator's frame id: the id
 * advances mid-frame at the world snapshot, while the GUI stage the second
 * window belongs to runs after it, so an id-keyed reset would cut the stream
 * in two. {@link #beginFrame(long)} snapshots the finished frame's readings
 * into the {@code lastFrame*} fields before it resets, so the frame that just
 * ended stays readable after the boundary.
 *
 * <p>Render-thread only, like the recorder that owns it.
 */
public final class FrameLinearRing {

    private static final int INITIAL_COMMAND_CAPACITY = 1024;

    private long frameId = Long.MIN_VALUE;
    private int size;
    private int byteCursor;
    private int worldEndIndex = -1;
    private int guiEndIndex = -1;
    private int lastFrameSize;
    private int lastFrameByteSize;
    private int lastFrameClosedWindows;

    private long[] stateKeys = new long[0];
    private int[] byteOffsets = new int[0];
    private int[] byteLengths = new int[0];
    private int[] formatIds = new int[0];
    private int[] drawModes = new int[0];
    private int[] vertexCounts = new int[0];

    /**
     * Opens the ring for a new frame: the finished frame's readings are
     * snapshotted into the {@code lastFrame*} fields, then the stream and the
     * window marks reset while the arrays' capacities are retained. The one
     * caller is the frame boundary, so this always resets - the coordinator's
     * frame id it is handed is informational only (it can stand still across
     * menu frames, which are still frames of this stream).
     */
    public void beginFrame(long frameId) {
        this.lastFrameSize = this.size;
        this.lastFrameByteSize = this.byteCursor;
        this.lastFrameClosedWindows = closedWindows();
        this.frameId = frameId;
        this.size = 0;
        this.byteCursor = 0;
        this.worldEndIndex = -1;
        this.guiEndIndex = -1;
    }

    /** The finished frame's command count, snapshotted at the last {@link #beginFrame(long)}. */
    public int lastFrameSize() {
        return this.lastFrameSize;
    }

    /** The finished frame's accepted byte total, snapshotted at the last {@link #beginFrame(long)}. */
    public int lastFrameByteSize() {
        return this.lastFrameByteSize;
    }

    /** The finished frame's closed window count (0, 1 or 2), snapshotted at the last {@link #beginFrame(long)}. */
    public int lastFrameClosedWindows() {
        return this.lastFrameClosedWindows;
    }

    /** The frame the ring is currently open for. */
    public long frameId() {
        return this.frameId;
    }

    /**
     * Appends one accepted batch's command.
     *
     * @return the command's index in this frame's stream
     */
    public int append(long stateKey, int formatId, int drawMode, int vertexCount, int strideBytes) {
        int index = this.size;
        ensureCapacity(index + 1);
        int byteLength = vertexCount > 0 && strideBytes > 0 ? vertexCount * strideBytes : 0;
        this.stateKeys[index] = stateKey;
        this.byteOffsets[index] = this.byteCursor;
        this.byteLengths[index] = byteLength;
        this.formatIds[index] = formatId;
        this.drawModes[index] = drawMode;
        this.vertexCounts[index] = vertexCount;
        this.byteCursor += byteLength;
        this.size = index + 1;
        return index;
    }

    /** Closes the world window at the current end of the stream (first call per frame wins). */
    public void markWorldEnd() {
        if (this.worldEndIndex < 0) {
            this.worldEndIndex = this.size;
        }
    }

    /** Closes the GUI window at the current end of the stream (first call per frame wins). */
    public void markGuiEnd() {
        if (this.guiEndIndex < 0) {
            this.guiEndIndex = this.size;
        }
    }

    /** How many commands this frame's stream holds. */
    public int size() {
        return this.size;
    }

    /** The frame's accepted vertex bytes, laid end to end. */
    public int byteSize() {
        return this.byteCursor;
    }

    /** The command index the world window closes at, or -1 while it is still open. */
    public int worldEndIndex() {
        return this.worldEndIndex;
    }

    /** The command index the GUI window closes at, or -1 while it is still open. */
    public int guiEndIndex() {
        return this.guiEndIndex;
    }

    /**
     * How many windows the frame's stream has closed so far (0, 1 or 2): the
     * final form records a vanilla frame in at most these two windows.
     */
    public int closedWindows() {
        return (this.worldEndIndex >= 0 ? 1 : 0) + (this.guiEndIndex >= 0 ? 1 : 0);
    }

    public long stateKeyAt(int index) {
        return this.stateKeys[index];
    }

    public int byteOffsetAt(int index) {
        return this.byteOffsets[index];
    }

    public int byteLengthAt(int index) {
        return this.byteLengths[index];
    }

    public int formatIdAt(int index) {
        return this.formatIds[index];
    }

    public int drawModeAt(int index) {
        return this.drawModes[index];
    }

    public int vertexCountAt(int index) {
        return this.vertexCounts[index];
    }

    private void ensureCapacity(int needed) {
        if (needed <= this.stateKeys.length) {
            return;
        }
        int grown = this.stateKeys.length == 0 ? INITIAL_COMMAND_CAPACITY : this.stateKeys.length;
        while (grown < needed) {
            grown *= 2;
        }
        this.stateKeys = java.util.Arrays.copyOf(this.stateKeys, grown);
        this.byteOffsets = java.util.Arrays.copyOf(this.byteOffsets, grown);
        this.byteLengths = java.util.Arrays.copyOf(this.byteLengths, grown);
        this.formatIds = java.util.Arrays.copyOf(this.formatIds, grown);
        this.drawModes = java.util.Arrays.copyOf(this.drawModes, grown);
        this.vertexCounts = java.util.Arrays.copyOf(this.vertexCounts, grown);
    }
}
