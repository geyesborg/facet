package org.soutalab.facet.glcompat.backend;

import java.util.Locale;

/**
 * Process-wide accounting of the draws {@link DirectGlDrawAssembler} dropped, by reason,
 * for the verify summary. The assembler always kept a bare total ({@code droppedDraws}),
 * but no verify line read it and no reason was recorded, so a draw that died at program
 * resolution - the store naming a foreign or zero program - was invisible to every leg:
 * the refusal census covers only refusals inside the sink, and the assembler's drop sites
 * sit outside it. This census is the readout those drops were missing; its total and the
 * assembler's own total count the same events.
 *
 * <p>The reason totals alone could not attribute a drop to the state that produced it
 * (glprobe (b), second diagnosis): the same reason fires for different scenes, and the
 * mechanism behind a {@code no_program} drop turns on the exact program id the store
 * named. The census therefore also keeps the context of the most recent drops - reason,
 * bound vertex array, the store's current program, and the first failing attribute's
 * index and buffer - in a bounded ring of preallocated primitive arrays, so recording a
 * drop allocates nothing on the draw path. The verify summary aggregates the ring by
 * reason and vertex array and prints its tail with the full context.
 *
 * <p>A {@code repack_failed} drop additionally records the extent the bounds check
 * failed on - the attribute's offset and effective stride, the shadow's capacity, and
 * the vertex range the repack was copying (glprobe residual diagnosis, seat B): the
 * three shapes that can overflow the check (a raw-address offset, an oversized stride,
 * a tiny shadow) are indistinguishable without those numbers, and the failing
 * attribute's identity alone cannot split them. Non-repack drops record -1 there.
 *
 * <p>One extent overflow is not a drop in the breach sense: an <i>indirect</i> command
 * whose range runs past the shadow's current extent ({@code indirect_extent_pending}).
 * An indirect command list names the bake arena's final extent from the start, and the
 * slots past the not-yet-baked frontier are dead in real GL - the guest's GPU culling
 * pass zeroes their instanceCount, a write the shadow decode cannot observe - so the
 * command draws nothing there either way (fp2 reruns #12/#13; derivation
 * FP2-MIRROR-LAG-DERIVATION-2026-12-01 §5.1). Those refusals are counted here under
 * their own reason and in the dedicated {@code indirectExtentSkips} readout, and their
 * context still lands in the ring - but they charge no profile Breach: the guest's
 * traffic is contract-legal, and charging it made the breach census report a defect
 * the guest does not have. A direct (non-indirect) draw's extent overflow stays
 * {@code repack_failed} with its Breach: there the overflow can be a real defect.
 *
 * <p>An indirect extent skip additionally records the refused command's shadow
 * instanceCount and the shadow capacity of every resolved attribute (the F2
 * extension, DIAG-FP2-3B-2026-12-02 §6.3): rerun #14's terminal stream could not be
 * split into "guest-reserved slots the GPU culling pass zeroed" versus "a live pass
 * whose draws all fell" from the failing attribute alone - the instanceCount says
 * whether the command itself was a reservation, and the full capacity list says
 * whether the bake arena was bound on another attribute of the same array. Non-skip
 * contexts record -1 / an empty list there. The capacities are recorded up to
 * {@link #MAX_RECORDED_ATTRIB_CAPS} attributes; the context also carries the true
 * resolved-attribute count, so a truncation is visible rather than silent.
 *
 * <p>The {@code indirectExtentSkips} counter is a since-boot cumulative - it has no
 * decreasing path - so the summary also prints {@code indirectExtentSkipsWindow},
 * the delta since the previous {@code dropSummary()} call. The acceptance bar for
 * the skip stream is a rate (delta zero over a post-bake window), never the
 * cumulative reaching zero (DIAG-FP2-3B-2026-12-02 §6.1, correcting
 * FP2-MIRROR-LAG-DERIVATION-2026-12-01 §5.2).
 */
public final class DirectGlDropCensus {
    public enum Reason {
        NO_PROGRAM, PROGRAM_NOT_LINKED, PROGRAM_FAILED, PROGRAM_NO_SINK_HANDLE,
        NO_SINK, NONPOSITIVE_COUNT, NO_ATTRIBS, ATTRIB_BUFFER_UNREADY,
        INDICES_UNREADABLE, EMPTY_RANGE, REPACK_FAILED, ELEMENT_BUFFER_UNREADY,
        INDEX_SPAN_FAILED, QUAD_INDICES_FAILED, INDIRECT_BUFFER_UNREADY,
        MULTIDRAW_UNREADABLE, FRAMEBUFFER_FEEDBACK, FRAMEBUFFER_UNREALIZED,
        INSTANCED_DRAW_REFUSED, INDIRECT_COUNT_REFUSED, INDIRECT_EXTENT_PENDING,
        ADJACENCY_REQUIRES_GEOMETRY_SHADER;

        public String key() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    private static final Reason[] REASONS = Reason.values();
    private static final long[] COUNTS = new long[REASONS.length];

    /** How many of the most recent drop contexts the ring retains. */
    public static final int CONTEXT_RING_CAPACITY = 64;

    /**
     * How many attribute capacities one context records at most. A vertex array's
     * resolved attribute list is guest-shaped and unbounded in principle; the ring
     * stays preallocated, so the capacities are recorded up to this width and the
     * true count rides beside them (see {@link DropContext#attribCount()}).
     */
    public static final int MAX_RECORDED_ATTRIB_CAPS = 32;

    /** How many ring entries the verify summary's tail prints, oldest first. */
    private static final int CONTEXT_TAIL_ENTRIES = 8;

    // The drop-context ring: parallel preallocated arrays, written round-robin under the
    // COUNTS lock. attribIndex / attribBuffer are -1 when the drop is not an attribute
    // failure; attribBuffer is the attribute's own buffer id when it is (0 is a real
    // value there - an attribute naming no buffer is one of the unready shapes).
    private static final int[] RING_REASONS = new int[CONTEXT_RING_CAPACITY];
    private static final int[] RING_VERTEX_ARRAYS = new int[CONTEXT_RING_CAPACITY];
    private static final int[] RING_PROGRAMS = new int[CONTEXT_RING_CAPACITY];
    private static final int[] RING_ATTRIBS = new int[CONTEXT_RING_CAPACITY];
    private static final int[] RING_BUFFERS = new int[CONTEXT_RING_CAPACITY];
    // The repack extent, recorded for repack_failed drops only (-1 elsewhere): the
    // offset is a long because the raw-address shape it exists to expose is one.
    private static final long[] RING_REPACK_OFFSETS = new long[CONTEXT_RING_CAPACITY];
    private static final int[] RING_REPACK_STRIDES = new int[CONTEXT_RING_CAPACITY];
    private static final int[] RING_REPACK_CAPACITIES = new int[CONTEXT_RING_CAPACITY];
    private static final int[] RING_REPACK_RANGE_STARTS = new int[CONTEXT_RING_CAPACITY];
    private static final int[] RING_REPACK_RANGE_COUNTS = new int[CONTEXT_RING_CAPACITY];
    // The indirect-skip extension (F2): the refused command's shadow instanceCount
    // (-1 when the context is not an indirect extent skip) and every resolved
    // attribute's shadow capacity, in resolved order. Generic (synthesized) columns
    // and attributes whose buffer has no shadow record -1. The capacities live in a
    // fixed-width preallocated block per slot; RING_ATTRIB_COUNTS holds the true
    // resolved-attribute count, which may exceed the recorded width.
    private static final int[] RING_INSTANCE_COUNTS = new int[CONTEXT_RING_CAPACITY];
    private static final int[] RING_ATTRIB_COUNTS = new int[CONTEXT_RING_CAPACITY];
    private static final int[][] RING_ATTRIB_CAPS =
            new int[CONTEXT_RING_CAPACITY][MAX_RECORDED_ATTRIB_CAPS];
    private static int ringWrite;
    private static long contextsRecorded;

    static {
        java.util.Arrays.fill(RING_INSTANCE_COUNTS, -1);
    }

    /** The cumulative skip total the previous {@link #dropSummary()} printed; the
     *  window readout is the difference. Guarded by the COUNTS lock, like the rest. */
    private static long lastSummaryIndirectExtentSkips;

    /** One drop's context, as the ring retains it. The repack extent fields are -1
     *  unless the drop is a {@code repack_failed} whose bounds check recorded them.
     *  {@code instanceCount} is the refused indirect command's shadow instanceCount
     *  (-1 unless the context is an indirect extent skip); {@code attribCaps} holds
     *  the recorded attribute shadow capacities in resolved order (at most
     *  {@link #MAX_RECORDED_ATTRIB_CAPS} of the {@code attribCount} resolved
     *  attributes; empty unless the context is an indirect extent skip). */
    public record DropContext(Reason reason, int vertexArray, int currentProgram,
                              int attribIndex, int attribBuffer,
                              long repackOffset, int repackStride, int repackShadowCapacity,
                              int repackRangeStart, int repackRangeCount,
                              int instanceCount, int attribCount, int[] attribCaps) {}

    private DirectGlDropCensus() {}

    public static void note(Reason reason) {
        // A dropped draw while a mod GL profile is active is also a Breach of that profile's
        // contract (see ModProfileCensus); the drop's own count here is unchanged.
        org.soutalab.facet.glcompat.capture.ModProfileCensus.noteBreach("drop " + reason.key());
        synchronized (COUNTS) {
            COUNTS[reason.ordinal()]++;
        }
    }

    /**
     * Counts one drop and records its context in the ring: the bound vertex array, the
     * program store's current program at the drop, and the first failing attribute's
     * index and buffer ({@code -1} when the drop is not an attribute failure).
     */
    public static void note(Reason reason, int vertexArray, int currentProgram,
                            int attribIndex, int attribBuffer) {
        note(reason, vertexArray, currentProgram, attribIndex, attribBuffer,
                -1L, -1, -1, -1, -1);
    }

    /**
     * Counts one drop and records its context with the repack extent the bounds check
     * failed on: the failing attribute's {@code offset} and {@code effectiveStride}, the
     * shadow's {@code capacity}, and the {@code rangeStart} / {@code rangeCount} of the
     * vertex range being copied. Only a {@code repack_failed} note carries real values
     * here; every other drop records -1 (see the class comment).
     */
    public static void note(Reason reason, int vertexArray, int currentProgram,
                            int attribIndex, int attribBuffer,
                            long repackOffset, int repackStride, int repackShadowCapacity,
                            int repackRangeStart, int repackRangeCount) {
        org.soutalab.facet.glcompat.capture.ModProfileCensus.noteBreach("drop " + reason.key());
        record(reason, vertexArray, currentProgram, attribIndex, attribBuffer,
                repackOffset, repackStride, repackShadowCapacity,
                repackRangeStart, repackRangeCount);
    }

    /**
     * Counts one indirect extent skip and records its context exactly as a
     * {@code repack_failed} note does - same ring, same extent fields - but charges
     * NO profile Breach (see the class comment): the refused command is a GPU-gated
     * slot of a sparse indirect array, not a guest defect. The count lands under
     * {@link Reason#INDIRECT_EXTENT_PENDING} and is the value the verify summary
     * prints as {@code indirectExtentSkips}.
     */
    public static void noteIndirectExtentSkip(int vertexArray, int currentProgram,
                                              int attribIndex, int attribBuffer,
                                              long repackOffset, int repackStride,
                                              int repackShadowCapacity,
                                              int repackRangeStart, int repackRangeCount) {
        noteIndirectExtentSkip(vertexArray, currentProgram, attribIndex, attribBuffer,
                repackOffset, repackStride, repackShadowCapacity,
                repackRangeStart, repackRangeCount, -1, null, 0);
    }

    /**
     * The skip note with the F2 discrimination context: the refused command's shadow
     * {@code instanceCount} and the shadow capacities of all resolved attributes
     * ({@code attribCaps}, of which the first {@code attribCount} entries are read;
     * the caller may pass a reused scratch array - the values are copied into the
     * ring). An instanceCount of 0 would mean the command was a guest reservation
     * (its draws are GPU-gated off in real GL either way); a live count with the
     * arena's capacity present on another attribute points the seat hunt at the
     * binding, not the adoption.
     */
    public static void noteIndirectExtentSkip(int vertexArray, int currentProgram,
                                              int attribIndex, int attribBuffer,
                                              long repackOffset, int repackStride,
                                              int repackShadowCapacity,
                                              int repackRangeStart, int repackRangeCount,
                                              int instanceCount, int[] attribCaps,
                                              int attribCount) {
        record(Reason.INDIRECT_EXTENT_PENDING, vertexArray, currentProgram,
                attribIndex, attribBuffer, repackOffset, repackStride,
                repackShadowCapacity, repackRangeStart, repackRangeCount,
                instanceCount, attribCaps, attribCount);
    }

    /** How many indirect extent skips have been counted since boot. */
    public static long indirectExtentSkips() {
        synchronized (COUNTS) {
            return COUNTS[Reason.INDIRECT_EXTENT_PENDING.ordinal()];
        }
    }

    /** The counting and ring recording every note shares; the Breach charge is the caller's. */
    private static void record(Reason reason, int vertexArray, int currentProgram,
                               int attribIndex, int attribBuffer,
                               long repackOffset, int repackStride, int repackShadowCapacity,
                               int repackRangeStart, int repackRangeCount) {
        record(reason, vertexArray, currentProgram, attribIndex, attribBuffer,
                repackOffset, repackStride, repackShadowCapacity,
                repackRangeStart, repackRangeCount, -1, null, 0);
    }

    /** The full recording, with the indirect-skip extension fields (see
     *  {@link #noteIndirectExtentSkip(int, int, int, int, long, int, int, int, int, int, int[], int)}).
     *  Every slot write sets the extension fields too, so a reused slot never leaks
     *  the previous occupant's instanceCount or capacities. */
    private static void record(Reason reason, int vertexArray, int currentProgram,
                               int attribIndex, int attribBuffer,
                               long repackOffset, int repackStride, int repackShadowCapacity,
                               int repackRangeStart, int repackRangeCount,
                               int instanceCount, int[] attribCaps, int attribCount) {
        synchronized (COUNTS) {
            COUNTS[reason.ordinal()]++;
            int slot = ringWrite;
            RING_REASONS[slot] = reason.ordinal();
            RING_VERTEX_ARRAYS[slot] = vertexArray;
            RING_PROGRAMS[slot] = currentProgram;
            RING_ATTRIBS[slot] = attribIndex;
            RING_BUFFERS[slot] = attribBuffer;
            RING_REPACK_OFFSETS[slot] = repackOffset;
            RING_REPACK_STRIDES[slot] = repackStride;
            RING_REPACK_CAPACITIES[slot] = repackShadowCapacity;
            RING_REPACK_RANGE_STARTS[slot] = repackRangeStart;
            RING_REPACK_RANGE_COUNTS[slot] = repackRangeCount;
            RING_INSTANCE_COUNTS[slot] = instanceCount;
            RING_ATTRIB_COUNTS[slot] = attribCount;
            int recorded = Math.min(Math.max(attribCount, 0), MAX_RECORDED_ATTRIB_CAPS);
            for (int i = 0; i < recorded; i++) {
                RING_ATTRIB_CAPS[slot][i] = attribCaps != null && i < attribCaps.length
                        ? attribCaps[i] : -1;
            }
            for (int i = recorded; i < MAX_RECORDED_ATTRIB_CAPS; i++) {
                RING_ATTRIB_CAPS[slot][i] = -1;
            }
            ringWrite = (slot + 1) % CONTEXT_RING_CAPACITY;
            contextsRecorded++;
        }
    }

    /** How many drops have recorded a context since boot; the ring holds the last {@link #CONTEXT_RING_CAPACITY}. */
    public static long contextsRecorded() {
        synchronized (COUNTS) {
            return contextsRecorded;
        }
    }

    /** The ring's current contents, oldest first. */
    public static java.util.List<DropContext> contextRing() {
        synchronized (COUNTS) {
            int size = (int) Math.min(contextsRecorded, CONTEXT_RING_CAPACITY);
            java.util.List<DropContext> out = new java.util.ArrayList<>(size);
            int oldest = contextsRecorded <= CONTEXT_RING_CAPACITY ? 0 : ringWrite;
            for (int i = 0; i < size; i++) {
                int slot = (oldest + i) % CONTEXT_RING_CAPACITY;
                int recordedCaps = Math.min(Math.max(RING_ATTRIB_COUNTS[slot], 0),
                        MAX_RECORDED_ATTRIB_CAPS);
                int[] caps = new int[recordedCaps];
                System.arraycopy(RING_ATTRIB_CAPS[slot], 0, caps, 0, recordedCaps);
                out.add(new DropContext(REASONS[RING_REASONS[slot]], RING_VERTEX_ARRAYS[slot],
                        RING_PROGRAMS[slot], RING_ATTRIBS[slot], RING_BUFFERS[slot],
                        RING_REPACK_OFFSETS[slot], RING_REPACK_STRIDES[slot],
                        RING_REPACK_CAPACITIES[slot], RING_REPACK_RANGE_STARTS[slot],
                        RING_REPACK_RANGE_COUNTS[slot],
                        RING_INSTANCE_COUNTS[slot], RING_ATTRIB_COUNTS[slot], caps));
            }
            return out;
        }
    }

    public static long count(Reason reason) {
        synchronized (COUNTS) {
            return COUNTS[reason.ordinal()];
        }
    }

    public static long total() {
        synchronized (COUNTS) {
            long total = 0;
            for (Reason reason : REASONS) {
                total += COUNTS[reason.ordinal()];
            }
            return total;
        }
    }

    public static String dropSummary() {
        synchronized (COUNTS) {
            long total = 0;
            StringBuilder reasons = new StringBuilder();
            for (Reason reason : REASONS) {
                long count = COUNTS[reason.ordinal()];
                total += count;
                if (!reasons.isEmpty()) reasons.append(' ');
                reasons.append(reason.key()).append('=').append(count);
            }
            // The skip counter is a since-boot cumulative (it never decreases), so
            // beside it the summary prints the window: the delta since the previous
            // dropSummary() call. A leg reading two summaries judges the skip RATE
            // (the F1 bar form) instead of an absolute the counter cannot reach.
            long skips = COUNTS[Reason.INDIRECT_EXTENT_PENDING.ordinal()];
            long skipsWindow = skips - lastSummaryIndirectExtentSkips;
            lastSummaryIndirectExtentSkips = skips;
            return "directGlDroppedDraws=" + total + " directGlDroppedByReason[" + reasons + ']'
                    + " indirectExtentSkips=" + skips
                    + " indirectExtentSkipsWindow=" + skipsWindow
                    + " " + contextSummaryLocked();
        }
    }

    /**
     * The ring's readout for the verify summary: how many contexts were recorded in all,
     * the retained ring aggregated by reason and vertex array, and the ring's tail with
     * each entry's full context (the program id and the failing attribute are what split
     * the mechanisms a bare reason cannot). Caller holds the COUNTS lock.
     */
    private static String contextSummaryLocked() {
        int size = (int) Math.min(contextsRecorded, CONTEXT_RING_CAPACITY);
        int oldest = contextsRecorded <= CONTEXT_RING_CAPACITY ? 0 : ringWrite;
        java.util.Map<Long, Integer> byReasonVao = new java.util.LinkedHashMap<>();
        for (int i = 0; i < size; i++) {
            int slot = (oldest + i) % CONTEXT_RING_CAPACITY;
            long key = ((long) RING_REASONS[slot] << 32) | (RING_VERTEX_ARRAYS[slot] & 0xFFFF_FFFFL);
            byReasonVao.merge(key, 1, Integer::sum);
        }
        StringBuilder aggregate = new StringBuilder();
        for (java.util.Map.Entry<Long, Integer> entry : byReasonVao.entrySet()) {
            if (!aggregate.isEmpty()) aggregate.append(' ');
            aggregate.append(REASONS[(int) (entry.getKey() >> 32)].key())
                    .append('@').append((int) (long) entry.getKey())
                    .append('=').append(entry.getValue());
        }
        StringBuilder tail = new StringBuilder();
        for (int i = Math.max(0, size - CONTEXT_TAIL_ENTRIES); i < size; i++) {
            int slot = (oldest + i) % CONTEXT_RING_CAPACITY;
            if (!tail.isEmpty()) tail.append("; ");
            tail.append(REASONS[RING_REASONS[slot]].key())
                    .append(" vao=").append(RING_VERTEX_ARRAYS[slot])
                    .append(" prog=").append(RING_PROGRAMS[slot])
                    .append(" attrib=").append(RING_ATTRIBS[slot])
                    .append(" buf=").append(RING_BUFFERS[slot]);
            if (RING_REPACK_OFFSETS[slot] != -1L) {
                // The repack extent: offset/stride/capacity/range are what split the
                // three overflow shapes (raw-address offset, oversized stride, tiny
                // shadow), so a repack tail entry is incomplete without them.
                tail.append(" off=").append(RING_REPACK_OFFSETS[slot])
                        .append(" stride=").append(RING_REPACK_STRIDES[slot])
                        .append(" cap=").append(RING_REPACK_CAPACITIES[slot])
                        .append(" range=").append(RING_REPACK_RANGE_STARTS[slot])
                        .append('+').append(RING_REPACK_RANGE_COUNTS[slot]);
            }
            if (RING_INSTANCE_COUNTS[slot] >= 0) {
                // The refused indirect command's shadow instanceCount (F2): 0 marks
                // a guest reservation slot, a live count a real command.
                tail.append(" inst=").append(RING_INSTANCE_COUNTS[slot]);
            }
            if (RING_ATTRIB_COUNTS[slot] > 0) {
                // Every resolved attribute's shadow capacity (F2): the arena's
                // capacity appearing on a non-failing attribute is the signature
                // that splits a binding seat from an adoption lag. A +N suffix
                // marks a list longer than the recorded width.
                int recorded = Math.min(RING_ATTRIB_COUNTS[slot], MAX_RECORDED_ATTRIB_CAPS);
                tail.append(" caps=[");
                for (int c = 0; c < recorded; c++) {
                    if (c > 0) tail.append(',');
                    tail.append(RING_ATTRIB_CAPS[slot][c]);
                }
                tail.append(']');
                if (RING_ATTRIB_COUNTS[slot] > recorded) {
                    tail.append('+').append(RING_ATTRIB_COUNTS[slot] - recorded);
                }
            }
        }
        return "directGlDropContexts=" + contextsRecorded
                + " directGlDropContextByReasonVao[" + aggregate + ']'
                + " directGlDropContextTail[" + tail + ']';
    }
}
