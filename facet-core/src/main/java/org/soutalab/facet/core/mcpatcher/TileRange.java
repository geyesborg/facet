package org.soutalab.facet.core.mcpatcher;

import java.util.ArrayList;
import java.util.List;

/**
 * The {@code tiles=} list grammar shared by CTM and CIT: single indices,
 * {@code a-b} ranges, and the two non-tile tokens {@code <skip>} and
 * {@code <null>}, which keep their slot (so neighbour-position arithmetic
 * stays aligned) but resolve to {@link #SKIP}.
 */
public final class TileRange {

    public static final int SKIP = -1;

    /** The widest closed {@code a-b} range {@link #expand} will expand; a wider one is SKIP. */
    public static final long MAX_RANGE_SPAN = 65_536L;

    private TileRange() {
    }

    /** Expands a token list into slot values; unparseable tokens become SKIP. */
    public static List<Integer> expand(List<String> tokens) {
        List<Integer> out = new ArrayList<>();
        for (String token : tokens) {
            String t = token.trim();
            if (t.equals("<skip>") || t.equals("<null>") || t.equals("skip") || t.equals("null")) {
                out.add(SKIP);
                continue;
            }
            int dash = t.indexOf('-', 1);
            if (dash > 0) {
                try {
                    int a = Integer.parseInt(t.substring(0, dash).trim());
                    int b = Integer.parseInt(t.substring(dash + 1).trim());
                    long span = Math.abs((long) b - (long) a);
                    if (span > MAX_RANGE_SPAN) {
                        out.add(SKIP);
                        continue;
                    }
                    if (b >= a) {
                        for (long i = a; i <= b; i++) {
                            out.add((int) i);
                        }
                    } else {
                        for (long i = a; i >= b; i--) {
                            out.add((int) i);
                        }
                    }
                    continue;
                } catch (NumberFormatException e) {
                    out.add(SKIP);
                    continue;
                }
            }
            try {
                out.add(Integer.parseInt(t));
            } catch (NumberFormatException e) {
                out.add(SKIP);
            }
        }
        return out;
    }

    /**
     * Parses a {@code weights=} list. An absent list is all 1s; a short
     * list pads with the average of the defined weights (the grammar's
     * expansion, integer division), so trailing tiles keep the pack's
     * intended share instead of dropping to 1. Extra weights are ignored.
     */
    public static int[] weights(List<String> tokens, int slots) {
        int[] w = new int[Math.max(slots, 0)];
        java.util.Arrays.fill(w, 1);
        int defined = Math.min(tokens.size(), w.length);
        long sum = 0;
        for (int i = 0; i < defined; i++) {
            try {
                w[i] = Math.max(0, Integer.parseInt(tokens.get(i).trim()));
            } catch (NumberFormatException e) {
                w[i] = 1;
            }
            sum += w[i];
        }
        if (defined > 0 && defined < w.length) {
            java.util.Arrays.fill(w, defined, w.length, (int) (sum / defined));
        }
        return w;
    }
}
