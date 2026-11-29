package org.soutalab.celtium.glcompat.backend;

import java.util.Locale;

/**
 * Process-wide accounting of the draws {@link DirectGlDrawAssembler} dropped, by reason,
 * for the verify summary. The assembler always kept a bare total ({@code droppedDraws}),
 * but no verify line read it and no reason was recorded, so a draw that died at program
 * resolution - the store naming a foreign or zero program - was invisible to every leg:
 * the refusal census covers only refusals inside the sink, and the assembler's drop sites
 * sit outside it. This census is the readout those drops were missing; its total and the
 * assembler's own total count the same events.
 */
public final class DirectGlDropCensus {
    public enum Reason {
        NO_PROGRAM, PROGRAM_NOT_LINKED, PROGRAM_FAILED, PROGRAM_NO_SINK_HANDLE,
        NO_SINK, NONPOSITIVE_COUNT, NO_ATTRIBS, ATTRIB_BUFFER_UNREADY,
        INDICES_UNREADABLE, EMPTY_RANGE, REPACK_FAILED, ELEMENT_BUFFER_UNREADY,
        INDEX_SPAN_FAILED, QUAD_INDICES_FAILED, INDIRECT_BUFFER_UNREADY,
        MULTIDRAW_UNREADABLE, FRAMEBUFFER_FEEDBACK, FRAMEBUFFER_UNREALIZED;

        public String key() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    private static final Reason[] REASONS = Reason.values();
    private static final long[] COUNTS = new long[REASONS.length];

    private DirectGlDropCensus() {}

    public static void note(Reason reason) {
        synchronized (COUNTS) {
            COUNTS[reason.ordinal()]++;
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
            return "directGlDroppedDraws=" + total + " directGlDroppedByReason[" + reasons + ']';
        }
    }
}
