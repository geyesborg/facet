/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 */
package org.soutalab.facet.vulkan.pack;

import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import org.soutalab.facet.core.DebugProps;

/**
 * The frame correspondence read Q9-6 requires for proving a pack frame reached the
 * screen: the executor notes each pack frame's stage outcomes under its frame ID,
 * and the present path completes the record for the frame it presents - the same
 * frame ID, the swapchain generation and image index it presented on, and whether
 * the presented input was the pack frame's final output or the normal path (no pack
 * frame recorded for that ID, or its final stage never ran). The branch counters
 * (per-stage executions, final-stage skips, pack vs normal presents) accumulate
 * whether or not the per-frame line is printed, and ride the executor's diagnostics
 * summary, so a leg reads the totals even with the line off.
 * <p>
 * The per-frame {@code FACET_PACK_FRAME} line is behind
 * {@code -Dfacet.vulkan.packFrameCorrespondence=true} (default off): one line per
 * presented frame is a flood outside a leg, and the counters are the always-on part.
 * Pending stage records are bounded (the eldest are dropped past the cap): a frame
 * whose present never arrives cannot grow the map without limit.
 */
public final class PackFrameCorrespondence {

    static final boolean PRINT =
            org.soutalab.facet.core.FacetDebugFlags.probeBool("facet.vulkan.packFrameCorrespondence");

    private static final int PENDING_CAP = 256;
    // C-5 (CPU-LEVER-SCAN-PACKRECORD-2026-12-07): pending records are stage
    // bitmasks, not joined strings. notePackFrame runs on every pack frame, and
    // the old shape paid a String.join allocation plus the map insertion even
    // though the only consumer checks are "final ran" and "final was skipped";
    // the printable stage list is rebuilt from the mask only when PRINT is on.
    private static final int BIT_BEGIN = 1;
    private static final int BIT_SHADOW = 1 << 1;
    private static final int BIT_GBUFFERS = 1 << 2;
    private static final int BIT_DEFERRED = 1 << 3;
    private static final int BIT_COMPOSITE = 1 << 4;
    private static final int BIT_FINAL = 1 << 5;
    private static final int FINAL_SKIPPED_BIT = 1 << 6;
    // #1822 next19: pending records live in a primitive ring, not a
    // Map<Long, Integer>: notePackFrame runs on every pack frame and the map
    // shape paid a Long box, an Integer box and a LinkedHashMap.Entry per
    // frame (plus an iterator on cap eviction). Frame IDs are issued in
    // increasing order and presents consume the eldest first, so a bounded
    // insertion-ordered ring of parallel arrays reproduces the map's exact
    // semantics (update-in-place on re-note, eldest eviction past the cap,
    // stale-prefix drop on present) with zero per-frame allocation.
    private static final Object PENDING_LOCK = new Object();
    private static final long[] PENDING_KEYS = new long[PENDING_CAP];
    private static final int[] PENDING_MASKS = new int[PENDING_CAP];
    private static int pendingHead;
    private static int pendingSize;

    /** Ring slot of {@code frameId}, or -1. Caller holds PENDING_LOCK. */
    private static int pendingIndexOf(long frameId) {
        for (int i = 0; i < pendingSize; i++) {
            int slot = pendingHead + i;
            if (slot >= PENDING_CAP) {
                slot -= PENDING_CAP;
            }
            if (PENDING_KEYS[slot] == frameId) {
                return slot;
            }
        }
        return -1;
    }

    /** Inserts or updates one pending record. Caller holds PENDING_LOCK. */
    private static void pendingPut(long frameId, int mask) {
        int existing = pendingIndexOf(frameId);
        if (existing >= 0) {
            PENDING_MASKS[existing] = mask;
            return;
        }
        if (pendingSize == PENDING_CAP) {
            pendingHead = pendingHead + 1 == PENDING_CAP ? 0 : pendingHead + 1;
            pendingSize--;
        }
        int slot = pendingHead + pendingSize;
        if (slot >= PENDING_CAP) {
            slot -= PENDING_CAP;
        }
        PENDING_KEYS[slot] = frameId;
        PENDING_MASKS[slot] = mask;
        pendingSize++;
    }

    /** Removes {@code frameId}; returns its mask or -1. Caller holds PENDING_LOCK. */
    private static int pendingRemove(long frameId) {
        int slot = pendingIndexOf(frameId);
        if (slot < 0) {
            return -1;
        }
        int mask = PENDING_MASKS[slot];
        // Shift the younger entries one slot towards the head to keep order.
        int offset = slot - pendingHead;
        if (offset < 0) {
            offset += PENDING_CAP;
        }
        for (int i = offset; i < pendingSize - 1; i++) {
            int from = pendingHead + i + 1;
            if (from >= PENDING_CAP) {
                from -= PENDING_CAP;
            }
            int to = pendingHead + i;
            if (to >= PENDING_CAP) {
                to -= PENDING_CAP;
            }
            PENDING_KEYS[to] = PENDING_KEYS[from];
            PENDING_MASKS[to] = PENDING_MASKS[from];
        }
        pendingSize--;
        return mask;
    }

    /** Drops the stale prefix (keys below {@code frameId}). Caller holds PENDING_LOCK. */
    private static void pendingDropStaleBefore(long frameId) {
        while (pendingSize > 0 && PENDING_KEYS[pendingHead] < frameId) {
            pendingHead = pendingHead + 1 == PENDING_CAP ? 0 : pendingHead + 1;
            pendingSize--;
        }
    }

    /** Pending record count, for contract tests. */
    static int pendingSizeForTest() {
        synchronized (PENDING_LOCK) {
            return pendingSize;
        }
    }
    private static final AtomicLong EXEC_STARTED = new AtomicLong();
    private static final AtomicLong PACK_FRAMES = new AtomicLong();
    private static final AtomicLong STAGE_BEGIN = new AtomicLong();
    private static final AtomicLong STAGE_SHADOW = new AtomicLong();
    private static final AtomicLong STAGE_GBUFFERS = new AtomicLong();
    private static final AtomicLong STAGE_DEFERRED = new AtomicLong();
    private static final AtomicLong STAGE_COMPOSITE = new AtomicLong();
    private static final AtomicLong STAGE_FINAL = new AtomicLong();
    private static final AtomicLong FINAL_SKIPPED = new AtomicLong();
    private static final AtomicLong PRESENT_PACK = new AtomicLong();
    private static final AtomicLong PRESENT_NORMAL = new AtomicLong();
    private static final AtomicLong PRESENT_TOTAL = new AtomicLong();

    private PackFrameCorrespondence() {
    }

    /**
     * Notes one executed pack frame: the stage names that ran, in order, and whether
     * this frame's final stage was skipped (its output never written).
     */
    public static void notePackFrame(long frameId, List<String> stagesRan, boolean finalSkipped) {
        PACK_FRAMES.incrementAndGet();
        int mask = finalSkipped ? FINAL_SKIPPED_BIT : 0;
        // Indexed loop: this runs once per pack frame and the enhanced-for
        // iterator over the caller's stage list was a per-frame allocation (#1822).
        for (int i = 0; i < stagesRan.size(); i++) {
            String stage = stagesRan.get(i);
            switch (stage) {
                case "begin" -> {
                    STAGE_BEGIN.incrementAndGet();
                    mask |= BIT_BEGIN;
                }
                case "shadow" -> {
                    STAGE_SHADOW.incrementAndGet();
                    mask |= BIT_SHADOW;
                }
                case "gbuffers" -> {
                    STAGE_GBUFFERS.incrementAndGet();
                    mask |= BIT_GBUFFERS;
                }
                case "deferred" -> {
                    STAGE_DEFERRED.incrementAndGet();
                    mask |= BIT_DEFERRED;
                }
                case "composite" -> {
                    STAGE_COMPOSITE.incrementAndGet();
                    mask |= BIT_COMPOSITE;
                }
                case "final" -> {
                    STAGE_FINAL.incrementAndGet();
                    mask |= BIT_FINAL;
                }
                default -> {
                }
            }
        }
        if (finalSkipped) {
            FINAL_SKIPPED.incrementAndGet();
        }
        synchronized (PENDING_LOCK) {
            pendingPut(frameId, mask);
        }
    }

    /** Rebuilds the printable stage list for the PRINT line from a pending mask. */
    private static String stagesString(int mask) {
        StringBuilder out = new StringBuilder();
        if ((mask & BIT_BEGIN) != 0) {
            out.append("begin");
        }
        if ((mask & BIT_SHADOW) != 0) {
            if (out.length() > 0) {
                out.append(',');
            }
            out.append("shadow");
        }
        if ((mask & BIT_GBUFFERS) != 0) {
            if (out.length() > 0) {
                out.append(',');
            }
            out.append("gbuffers");
        }
        if ((mask & BIT_DEFERRED) != 0) {
            if (out.length() > 0) {
                out.append(',');
            }
            out.append("deferred");
        }
        if ((mask & BIT_COMPOSITE) != 0) {
            if (out.length() > 0) {
                out.append(',');
            }
            out.append("composite");
        }
        if ((mask & BIT_FINAL) != 0) {
            if (out.length() > 0) {
                out.append(',');
            }
            out.append("final");
        }
        if ((mask & FINAL_SKIPPED_BIT) != 0) {
            if (out.length() > 0) {
                out.append(',');
            }
            out.append("finalSkipped");
        }
        return out.toString();
    }

    /**
     * Completes the correspondence for one present: {@code frameId} is the frame
     * whose work was last queued (the frame this present shows), and the presented
     * input counts as the pack's when a pack frame with a completed final stage is
     * on record for it.
     */
    public static void notePresent(long frameId, long swapGeneration, int imageIndex, boolean presented) {
        PRESENT_TOTAL.incrementAndGet();
        int stagesMask;
        synchronized (PENDING_LOCK) {
            stagesMask = pendingRemove(frameId);
            // The ring is insertion-ordered and frame IDs are issued in increasing
            // order, so stale entries form a prefix at the head: drop them until
            // the first live entry instead of scanning on every present.
            // The cap eviction in notePackFrame still bounds the ring even if an
            // out-of-order insert ever left a stale entry behind the prefix.
            pendingDropStaleBefore(frameId);
        }
        boolean packInput = stagesMask >= 0 && (stagesMask & BIT_FINAL) != 0 && (stagesMask & FINAL_SKIPPED_BIT) == 0;
        if (presented) {
            if (packInput) {
                PRESENT_PACK.incrementAndGet();
            } else {
                PRESENT_NORMAL.incrementAndGet();
            }
        }
        if (PRINT) {
            System.out.println("[Facet] FACET_PACK_FRAME frame=" + frameId
                    + " swapGen=" + swapGeneration + " image=" + imageIndex
                    + " presented=" + presented
                    + " presentInput=" + (packInput ? "pack" : "normal")
                    + " stages=[" + (stagesMask < 0 ? "none" : stagesString(stagesMask)) + "]"
                    + " counters=[" + summary() + "]");
        }
    }

    /**
     * Notes one executor entry that passed the extent gate and reached the head of
     * its recording: the started half of the started/completed pair whose completed
     * half is {@link #packFrames()} (diagnosis PACK-ON-ABORT-DIAGNOSIS-2026-11-29
     * section 7.3). The difference opens only for an execution that began recording
     * and never completed it - the native-death shape the pair exists to separate
     * from an executor that was never entered at all.
     */
    public static void noteExecStarted() {
        EXEC_STARTED.incrementAndGet();
    }

    /** Executor entries that began recording (the VERIFY line's {@code packExecStarted}). */
    public static long execStarted() {
        return EXEC_STARTED.get();
    }

    /** Pack frames executed (the VERIFY line's {@code packFrames}). */
    public static long packFrames() {
        return PACK_FRAMES.get();
    }

    /** Pack frames whose final stage was skipped (the VERIFY line's {@code finalSkipped}). */
    public static long finalSkipped() {
        return FINAL_SKIPPED.get();
    }

    /** Presents whose input was a pack frame's final output (the VERIFY line's {@code presentPack}). */
    public static long presentPack() {
        return PRESENT_PACK.get();
    }

    /** Presents whose input was the normal path (the VERIFY line's {@code presentNormal}). */
    public static long presentNormal() {
        return PRESENT_NORMAL.get();
    }

    /** {@return the branch counters, for diagnostics summaries}. */
    public static String summary() {
        return "packExecStarted=" + EXEC_STARTED.get()
                + " packFrames=" + PACK_FRAMES.get()
                + " begin=" + STAGE_BEGIN.get()
                + " shadow=" + STAGE_SHADOW.get()
                + " gbuffers=" + STAGE_GBUFFERS.get()
                + " deferred=" + STAGE_DEFERRED.get()
                + " composite=" + STAGE_COMPOSITE.get()
                + " final=" + STAGE_FINAL.get()
                + " finalSkipped=" + FINAL_SKIPPED.get()
                + " presentPack=" + PRESENT_PACK.get()
                + " presentNormal=" + PRESENT_NORMAL.get()
                + " presents=" + PRESENT_TOTAL.get();
    }
}
