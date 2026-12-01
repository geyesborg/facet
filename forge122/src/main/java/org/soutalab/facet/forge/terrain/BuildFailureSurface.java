package org.soutalab.facet.forge.terrain;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletionException;

/**
 * The surface for failed section builds (R-124 path 3): exception-completed builds
 * recorded by the drain, and snapshot fills that throw at issue recorded by
 * scheduleBuilds (BH7-1 - the same invisibility family, one step earlier).
 * <p>
 * The drain used to count an exception-completed build ({@code buildFailuresExceptional})
 * and drop it with the exception itself unread: the failure stayed inside the future, so
 * no log, census or VERIFY line anywhere could say what threw, for which section, or how
 * often per type. In the XA exhibition world that hid the dominant build failure for a
 * whole campaign - about 93% of issued builds completed exceptionally, the sections
 * looped diff -&gt; issue -&gt; silent drop forever, and residency plateaued below the
 * loaded set. This surface is what the drain records as it drops: the unwrapped
 * exception, counted per type, with the first section each type was seen at and the most
 * recent failure's section, message and stack head.
 * <p>
 * Read-only as an instrument: it never changes a build outcome. Recording happens on the
 * render thread in the drain; the readouts ride the driver's census line and debug
 * strings. All state is bounded - at most {@link #MAX_TYPES} distinct exception types are
 * tabulated (later types fold into an overflow count), messages are truncated, and only
 * the stack head of the most recent failure is kept.
 */
final class BuildFailureSurface {

    /** Distinct exception types tabulated; further types fold into {@link #overflowTypes}. */
    static final int MAX_TYPES = 16;
    /** Stack frames kept for the most recent failure. */
    static final int STACK_FRAMES = 5;
    /** Per-type entries spelled out in the detail line before folding into a remainder. */
    static final int DETAIL_TYPES = 8;
    /** Message characters kept per recorded failure. */
    static final int MAX_MESSAGE_CHARS = 120;

    private long total;
    private final Map<String, TypeRecord> types = new LinkedHashMap<>();
    private long overflowTypes;
    private String lastDetail;

    private static final class TypeRecord {
        long count;
        /** Section and top frame of this type's first recorded failure. */
        final String firstSeen;

        TypeRecord(String firstSeen) {
            this.firstSeen = firstSeen;
        }
    }

    /**
     * Records one failed build for section {@code (sectionX, sectionY, sectionZ)}.
     * {@code error} is the failure itself - a future's completion error from the drain,
     * or the exception a snapshot fill threw at issue; {@link CompletionException}
     * wrappers (the form a {@code supplyAsync} failure surfaces in) are unwrapped to the
     * throwing exception itself, so counts group by the real type.
     */
    synchronized void note(int sectionX, int sectionY, int sectionZ, Throwable error) {
        Throwable cause = unwrap(error);
        total++;
        String type = cause == null ? "unknown" : cause.getClass().getName();
        String section = "(" + sectionX + "," + sectionY + "," + sectionZ + ")";
        TypeRecord record = types.get(type);
        if (record == null) {
            if (types.size() < MAX_TYPES) {
                record = new TypeRecord(section + " @" + topFrame(cause));
                types.put(type, record);
            } else {
                overflowTypes++;
            }
        }
        if (record != null) {
            record.count++;
        }
        lastDetail = "section=" + section + " type=" + type
                + " message=" + message(cause) + " @" + stackHead(cause);
    }

    synchronized long total() {
        return total;
    }

    /** The census-line fragment: distinct type count and the most frequent type. */
    synchronized String censusFragment() {
        if (total == 0L) {
            return " buildFailureTypes=0 buildFailureTop=none";
        }
        String topType = "none";
        long topCount = 0L;
        for (Map.Entry<String, TypeRecord> entry : types.entrySet()) {
            if (entry.getValue().count > topCount) {
                topCount = entry.getValue().count;
                topType = entry.getKey();
            }
        }
        return " buildFailureTypes=" + types.size()
                + " buildFailureTop=" + topType + ":" + topCount;
    }

    /**
     * The debug-string lines: one per-type census (count and first-seen section per type)
     * and one line with the most recent failure's detail. Empty until a build has failed.
     */
    synchronized List<String> detailLines() {
        List<String> lines = new ArrayList<>();
        if (total == 0L) {
            return lines;
        }
        StringBuilder census = new StringBuilder("build failure surface: total=" + total);
        int shown = 0;
        for (Map.Entry<String, TypeRecord> entry : types.entrySet()) {
            if (shown >= DETAIL_TYPES) {
                break;
            }
            census.append(' ').append(entry.getKey()).append('=').append(entry.getValue().count)
                    .append(" first").append(entry.getValue().firstSeen);
            shown++;
        }
        int folded = types.size() - shown;
        if (folded > 0) {
            census.append(" +").append(folded).append(" more types");
        }
        if (overflowTypes > 0L) {
            census.append(" overflowTypes=").append(overflowTypes);
        }
        lines.add(census.toString());
        lines.add("build failure last: " + lastDetail);
        return lines;
    }

    private static Throwable unwrap(Throwable error) {
        Throwable cause = error;
        while (cause instanceof CompletionException && cause.getCause() != null) {
            cause = cause.getCause();
        }
        return cause;
    }

    private static String message(Throwable cause) {
        if (cause == null || cause.getMessage() == null) {
            return "none";
        }
        String message = cause.getMessage().replace('\n', ' ').replace('\r', ' ');
        return message.length() <= MAX_MESSAGE_CHARS
                ? message : message.substring(0, MAX_MESSAGE_CHARS) + "...";
    }

    private static String topFrame(Throwable cause) {
        if (cause == null || cause.getStackTrace().length == 0) {
            return "no stack";
        }
        return cause.getStackTrace()[0].toString();
    }

    private static String stackHead(Throwable cause) {
        if (cause == null || cause.getStackTrace().length == 0) {
            return "no stack";
        }
        StackTraceElement[] trace = cause.getStackTrace();
        StringBuilder head = new StringBuilder();
        int frames = Math.min(STACK_FRAMES, trace.length);
        for (int i = 0; i < frames; i++) {
            if (i > 0) {
                head.append(" <- ");
            }
            head.append(trace[i]);
        }
        return head.toString();
    }
}
