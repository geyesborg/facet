package org.soutalab.facet.glcompat.backend;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.lwjgl.system.MemoryUtil;
import org.soutalab.facet.core.FacetDebugFlags;

/**
 * The call-time payload census for the R-287 capture/adoption boundary
 * (DIAG-R287-B-LEG section 6's prescription): for every guest
 * {@code glBufferData} / {@code glBufferSubData} the capture entry records a
 * synchronous copy of the payload at the moment of the call, merged per
 * buffer name into a call-time image (last write wins, with a coverage bit
 * per byte). At the {@link LightLevelDump} seat in the assembler, each FP2
 * family draw's light span is then read twice - once from the adopted
 * shadow the draw actually consumed, once from the call-time image - and
 * the two readings are classified per vertex.
 *
 * <p>The classification is the H-D1 / H-D2 discriminator the b-leg record
 * prescribed. A vertex lit in the call-time image but dark in the shadow
 * ({@code lateDark}) was corrupted after the hand-over: the bytes the guest
 * passed were fine and something between the call and the adoption changed
 * them, which is H-D1's deferred-copy race family. A vertex already dark
 * in the call-time image ({@code snapDark} tracking {@code shadDark}, with
 * {@code lateDark} near zero) was dark at the hand-over itself, which
 * sends the hunt to H-D2: the guest's own upload-path selection under the
 * converter's advertised caps. A span the image does not cover counts in
 * {@code noSnap} instead of being silently treated as agreement, and a
 * buffer whose uploads exceeded the image bounds is marked oversize (its
 * spans read as {@code noSnap} and the snapshot header states the skip
 * count), so a blind spot is a stated number, never a false zero.
 *
 * <p>The snapshot hooks sit at the capture entry's three funnels - the
 * {@code glBufferData} dispatch, the transformer {@code glBufferData}
 * route, and {@code bufferSubDataFor}, the one funnel every sub-data door
 * (target, named, transformer) passes - so the copy is taken on the
 * calling thread inside the guest's own call, before the mirror write and
 * the executor write read the same memory for their own copies. Uploads
 * happen on the guest's bake threads while the census reads on the render
 * thread; every store access is serialized on one lock.
 *
 * <p>Armed through the consolidated probes switch,
 * {@code -Dfacet.debug.probes=facet.debug.captureSpanDump} (R-352 form: no
 * new direct property); the line bound is the probe key
 * {@code facet.debug.captureSpanDumpLimit}, the per-buffer image bound
 * {@code facet.debug.captureSpanDumpMaxBuffer} bytes and the total image
 * bound {@code facet.debug.captureSpanDumpMaxTotal} bytes. Disarmed, the
 * only cost is the {@link #enabled()} read at the three funnels and the
 * draw seat.
 */
public final class CaptureSpanDump {

    /** The line bound every run before the limit key existed was capped by. */
    static final int DEFAULT_MAX_LINES = 8192;

    static final int MAX_LINES = boundedLimit(
            FacetDebugFlags.probeInt("facet.debug.captureSpanDumpLimit", DEFAULT_MAX_LINES),
            DEFAULT_MAX_LINES);

    /** Per-buffer call-time image bound, in bytes. */
    static final int DEFAULT_MAX_BUFFER_BYTES = 128 * 1024 * 1024;

    static final int MAX_BUFFER_BYTES = boundedLimit(
            FacetDebugFlags.probeInt("facet.debug.captureSpanDumpMaxBuffer",
                    DEFAULT_MAX_BUFFER_BYTES),
            DEFAULT_MAX_BUFFER_BYTES);

    /** Total call-time image bound across all buffers, in bytes. */
    static final long DEFAULT_MAX_TOTAL_BYTES = 512L * 1024 * 1024;

    static final long MAX_TOTAL_BYTES = Math.max(1L,
            FacetDebugFlags.probeLong("facet.debug.captureSpanDumpMaxTotal",
                    DEFAULT_MAX_TOTAL_BYTES));

    /** A full table snapshot prints every this many family draws. */
    static final int TABLE_EVERY = 32768;

    /** Detail lines for late-dark-heavy draws, process-wide. */
    static final int DETAIL_DRAWS = 96;

    /** Vertices of one draw's light span the comparison scans at most. */
    static final int SCAN_CAP = 8192;

    // Aggregate slots per (program, pass) bucket.
    private static final int A_DRAWS = 0;
    private static final int A_VERTS = 1;
    private static final int A_SNAPDARK = 2;
    private static final int A_SHADDARK = 3;
    private static final int A_SNAPC1Z = 4;
    private static final int A_SHADC1Z = 5;
    private static final int A_LATEDARK = 6;
    private static final int A_LATELIT = 7;
    private static final int A_DIFF = 8;
    private static final int A_NOSNAP = 9;
    private static final int A_UNREADABLE = 10;
    private static final int A_SLOTS = 11;

    // scanCompare result slots.
    static final int S_SCANNED = 0;
    static final int S_SNAPDARK = 1;
    static final int S_SHADDARK = 2;
    static final int S_SNAPC1Z = 3;
    static final int S_SHADC1Z = 4;
    static final int S_LATEDARK = 5;
    static final int S_LATELIT = 6;
    static final int S_DIFF = 7;
    static final int S_NOSNAP = 8;
    static final int S_SLOTS = 9;

    private static volatile boolean enabled =
            FacetDebugFlags.probeBool("facet.debug.captureSpanDump");

    private static final Object LOCK = new Object();
    private static final Map<Integer, Snap> SNAPS = new HashMap<>();
    private static final Map<Long, long[]> TABLE = new HashMap<>();
    private static long writeSeq;
    private static long totalImageBytes;
    private static long skippedWrites;
    private static int lines;
    private static int suppressed;
    private static boolean capMarked;
    private static long familyDraws;
    private static int detailLines;

    private CaptureSpanDump() {}

    /** One buffer's merged call-time image and the provenance of its last write. */
    private static final class Snap {
        byte[] image = new byte[0];
        final BitSet covered = new BitSet();
        long lastSeq;
        long lastOffset;
        long lastSize;
        long calls;
        boolean oversize;
    }

    private static int boundedLimit(int value, int defaultValue) {
        return value >= 1 ? value : defaultValue;
    }

    public static boolean enabled() {
        return enabled;
    }

    /** Bucket key: program and pass (-1 for non-indirect draws). */
    static long key(int prog, int pass) {
        return ((long) (prog & 0xFFFFFF) << 12) | (pass + 2 & 0xFFF);
    }

    // -- call-time snapshot hooks (capture entry funnels) --

    /**
     * A guest {@code glBufferData} at call time: the buffer's image is
     * respecified - replaced by the new size, holding the payload bytes
     * when the call carried data, uncovered when it did not (GL leaves the
     * contents undefined then, and the census must not invent agreement).
     */
    public static void noteBufferData(int name, long size, long data) {
        if (!enabled || name == 0 || size < 0) {
            return;
        }
        synchronized (LOCK) {
            Snap snap = SNAPS.computeIfAbsent(name, k -> new Snap());
            snap.calls++;
            if (size > MAX_BUFFER_BYTES || size > Integer.MAX_VALUE - 8
                    || (size > snap.image.length
                            && totalImageBytes + ((int) size - snap.image.length) > MAX_TOTAL_BYTES)) {
                // A respec redefines the buffer: an image we cannot hold is
                // dropped, never left stale under the new definition.
                totalImageBytes -= snap.image.length;
                snap.image = new byte[0];
                snap.covered.clear();
                snap.oversize = true;
                skippedWrites++;
                return;
            }
            long growth = (int) size - snap.image.length;
            totalImageBytes += growth;
            snap.image = new byte[(int) size];
            snap.covered.clear();
            snap.lastSeq = ++writeSeq;
            snap.lastOffset = 0;
            snap.lastSize = size;
            if (data != 0L && size > 0) {
                ByteBuffer source = MemoryUtil.memByteBuffer(data, (int) size);
                source.get(snap.image);
                snap.covered.set(0, (int) size);
            }
        }
    }

    /**
     * A guest {@code glBufferSubData} at call time: the payload range is
     * copied into the buffer's image synchronously, inside the caller's own
     * call, before any other Facet read of the same guest memory.
     */
    public static void noteBufferSubData(int name, long offset, long size, long data) {
        if (!enabled || name == 0 || data == 0L || size <= 0 || offset < 0) {
            return;
        }
        synchronized (LOCK) {
            Snap snap = SNAPS.computeIfAbsent(name, k -> new Snap());
            snap.calls++;
            long end = offset + size;
            if (end > MAX_BUFFER_BYTES || end > Integer.MAX_VALUE - 8 || size > Integer.MAX_VALUE - 8) {
                // The write happened but was not recorded: any coverage the
                // range previously held is stale from here, so it is cleared
                // and the span reads as noSnap rather than as agreement.
                snap.covered.clear((int) Math.min(offset, snap.image.length),
                        (int) Math.min(end, snap.image.length));
                snap.oversize = true;
                skippedWrites++;
                return;
            }
            if (end > snap.image.length) {
                long growth = (int) end - snap.image.length;
                if (totalImageBytes + growth > MAX_TOTAL_BYTES) {
                    snap.covered.clear((int) Math.min(offset, snap.image.length),
                            snap.image.length);
                    snap.oversize = true;
                    skippedWrites++;
                    return;
                }
                totalImageBytes += growth;
                snap.image = java.util.Arrays.copyOf(snap.image, (int) end);
            }
            ByteBuffer source = MemoryUtil.memByteBuffer(data, (int) size);
            source.get(snap.image, (int) offset, (int) size);
            snap.covered.set((int) offset, (int) end);
            snap.lastSeq = ++writeSeq;
            snap.lastOffset = offset;
            snap.lastSize = size;
        }
    }

    /** The last write sequence recorded for a buffer, or -1 when nothing was snapshotted. */
    static long lastSeqForTest(int name) {
        synchronized (LOCK) {
            Snap snap = SNAPS.get(name);
            return snap == null ? -1 : snap.lastSeq;
        }
    }

    // -- draw-seat comparison --

    /**
     * The span comparison for one family draw: the light column's bytes
     * over the draw's vertex span, read from the adopted {@code shadow} and
     * from the call-time image of buffer {@code name}, in the same linear
     * form {@link LightLevelDump#scanLight} reads the shadow. Returns the
     * {@code S_*} slots, or null when the span leaves the shadow (the
     * caller's unreadable form). Vertices the image does not cover count
     * in {@code noSnap}; their shadow darkness still counts, so a blind
     * spot cannot masquerade as agreement.
     */
    static long[] scanCompare(int name, ByteBuffer shadow, long base, int stride, int count) {
        int scanned = Math.min(count, SCAN_CAP);
        if (scanned <= 0 || base < 0 || stride < 2) {
            return null;
        }
        long end = base + (long) (scanned - 1) * stride + 2;
        if (end > shadow.capacity()) {
            return null;
        }
        // The span's call-time bytes and coverage are lifted out under the
        // store lock (a concurrent respec may replace a buffer's image at
        // any moment); the classification itself runs lock-free on the copy.
        byte[] spanSnap = null;
        boolean[] spanCovered = null;
        synchronized (LOCK) {
            Snap snap = SNAPS.get(name);
            if (snap != null) {
                int spanBytes = (int) (end - base);
                spanSnap = new byte[spanBytes];
                spanCovered = new boolean[spanBytes];
                for (int i = 0; i < spanBytes; i++) {
                    long at = base + i;
                    if (at < snap.image.length && snap.covered.get((int) at)) {
                        spanSnap[i] = snap.image[(int) at];
                        spanCovered[i] = true;
                    }
                }
            }
        }
        long[] out = new long[S_SLOTS];
        out[S_SCANNED] = scanned;
        for (int v = 0; v < scanned; v++) {
            long at = base + (long) v * stride;
            int sc0 = shadow.get((int) at) & 0xFF;
            int sc1 = shadow.get((int) at + 1) & 0xFF;
            boolean shadDark = sc0 == 0 && sc1 == 0;
            if (shadDark) {
                out[S_SHADDARK]++;
            }
            if (sc1 == 0) {
                out[S_SHADC1Z]++;
            }
            int rel = (int) (at - base);
            if (spanSnap == null || !spanCovered[rel] || !spanCovered[rel + 1]) {
                out[S_NOSNAP]++;
                continue;
            }
            int nc0 = spanSnap[rel] & 0xFF;
            int nc1 = spanSnap[rel + 1] & 0xFF;
            boolean snapDark = nc0 == 0 && nc1 == 0;
            if (snapDark) {
                out[S_SNAPDARK]++;
            }
            if (nc1 == 0) {
                out[S_SNAPC1Z]++;
            }
            if (nc0 != sc0 || nc1 != sc1) {
                out[S_DIFF]++;
            }
            if (!snapDark && shadDark) {
                out[S_LATEDARK]++;
            } else if (snapDark && !shadDark) {
                out[S_LATELIT]++;
            }
        }
        return out;
    }

    /**
     * One family draw's comparison, aggregated under (program, pass).
     * {@code cmp} is {@link #scanCompare}'s result; a null {@code cmp} is
     * the unreadable form and only the bucket's unreadable count moves.
     * {@code buffer} and {@code spanBase} name the span for detail lines.
     */
    public static void noteDraw(int prog, int pass, int buffer, long spanBase, long[] cmp) {
        if (!enabled) {
            return;
        }
        synchronized (LOCK) {
            familyDraws++;
            long[] bucket = TABLE.computeIfAbsent(key(prog, pass), k -> new long[A_SLOTS]);
            bucket[A_DRAWS]++;
            if (cmp == null) {
                bucket[A_UNREADABLE]++;
            } else {
                bucket[A_VERTS] += cmp[S_SCANNED];
                bucket[A_SNAPDARK] += cmp[S_SNAPDARK];
                bucket[A_SHADDARK] += cmp[S_SHADDARK];
                bucket[A_SNAPC1Z] += cmp[S_SNAPC1Z];
                bucket[A_SHADC1Z] += cmp[S_SHADC1Z];
                bucket[A_LATEDARK] += cmp[S_LATEDARK];
                bucket[A_LATELIT] += cmp[S_LATELIT];
                bucket[A_DIFF] += cmp[S_DIFF];
                bucket[A_NOSNAP] += cmp[S_NOSNAP];
                if (detailLines < DETAIL_DRAWS && cmp[S_SCANNED] >= 16
                        && cmp[S_LATEDARK] * 2 >= cmp[S_SCANNED]) {
                    detailLines++;
                    Snap snap = SNAPS.get(buffer);
                    emit(detailLine(prog, pass, buffer, spanBase,
                            snap == null ? -1 : snap.lastSeq, cmp));
                }
            }
            if (familyDraws % TABLE_EVERY == 0) {
                for (String line : tableLines(familyDraws, TABLE, SNAPS.size(),
                        totalImageBytes, skippedWrites)) {
                    emit(line);
                }
            }
        }
    }

    /** The unreadable form of a family draw whose span the seat could not read at all. */
    public static void noteUnreadable(int prog, int pass) {
        noteDraw(prog, pass, 0, 0, null);
    }

    /** The late-dark detail line's field string. */
    static String detailLine(int prog, int pass, int buffer, long spanBase, long lastSeq,
                             long[] cmp) {
        return "prog=" + prog + " pass=" + pass + " buffer=" + buffer
                + " spanOff=" + spanBase + " lastSeq=" + lastSeq
                + " verts=" + cmp[S_SCANNED] + " lateDark=" + cmp[S_LATEDARK]
                + " diffVerts=" + cmp[S_DIFF] + " noSnap=" + cmp[S_NOSNAP];
    }

    /** One bucket's table line. */
    static String tableLine(int prog, int pass, long[] bucket) {
        return "prog=" + prog + " pass=" + pass
                + " draws=" + bucket[A_DRAWS] + " verts=" + bucket[A_VERTS]
                + " snapDark=" + bucket[A_SNAPDARK]
                + " snapDarkPct=" + pct(bucket[A_SNAPDARK], bucket[A_VERTS] - bucket[A_NOSNAP])
                + " shadDark=" + bucket[A_SHADDARK]
                + " shadDarkPct=" + pct(bucket[A_SHADDARK], bucket[A_VERTS])
                + " snapC1z=" + bucket[A_SNAPC1Z] + " shadC1z=" + bucket[A_SHADC1Z]
                + " lateDark=" + bucket[A_LATEDARK] + " lateLit=" + bucket[A_LATELIT]
                + " diffVerts=" + bucket[A_DIFF] + " noSnap=" + bucket[A_NOSNAP]
                + " unreadable=" + bucket[A_UNREADABLE];
    }

    /** The full snapshot: a header carrying the store's state, then one line per bucket, sorted. */
    static List<String> tableLines(long coveredDraws, Map<Long, long[]> table,
                                   int snapBuffers, long snapBytes, long snapSkipped) {
        List<String> out = new ArrayList<>();
        out.add("CSNAPSHOT draws=" + coveredDraws + " buckets=" + table.size()
                + " snapBuffers=" + snapBuffers + " snapBytes=" + snapBytes
                + " snapSkipped=" + snapSkipped);
        List<Long> keys = new ArrayList<>(table.keySet());
        keys.sort(null);
        for (long k : keys) {
            int prog = (int) (k >> 12 & 0xFFFFFF);
            int pass = (int) (k & 0xFFF) - 2;
            out.add(tableLine(prog, pass, table.get(k)));
        }
        return out;
    }

    private static String pct(long part, long whole) {
        if (whole <= 0) {
            return "n/a";
        }
        return String.format(java.util.Locale.ROOT, "%.1f", 100.0 * part / whole);
    }

    private static void emit(String fields) {
        if (lines >= MAX_LINES) {
            suppressed++;
            if (!capMarked) {
                capMarked = true;
                System.out.println("[Facet] FACET_CAPTURESPAN_CAP limit=" + MAX_LINES);
            }
            return;
        }
        lines++;
        System.out.println("[Facet] FACET_CAPTURESPAN " + fields);
    }

    // -- test seams (the flags are process properties; tests drive the state directly) --

    static synchronized void setEnabledForTest(boolean value) {
        enabled = value;
    }

    static void resetForTest() {
        synchronized (LOCK) {
            SNAPS.clear();
            TABLE.clear();
            writeSeq = 0;
            totalImageBytes = 0;
            skippedWrites = 0;
            lines = 0;
            suppressed = 0;
            capMarked = false;
            familyDraws = 0;
            detailLines = 0;
        }
    }

    static Map<Long, long[]> tableForTest() {
        synchronized (LOCK) {
            Map<Long, long[]> copy = new HashMap<>();
            TABLE.forEach((k, v) -> copy.put(k, v.clone()));
            return copy;
        }
    }

    static long familyDrawsForTest() {
        synchronized (LOCK) {
            return familyDraws;
        }
    }

    static byte[] snapImageForTest(int name) {
        synchronized (LOCK) {
            Snap snap = SNAPS.get(name);
            return snap == null ? null : snap.image.clone();
        }
    }

    static long skippedWritesForTest() {
        synchronized (LOCK) {
            return skippedWrites;
        }
    }
}
