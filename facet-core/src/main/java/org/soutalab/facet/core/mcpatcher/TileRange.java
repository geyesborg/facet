package org.soutalab.facet.core.mcpatcher;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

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

    /**
     * Total expanded-slot budget per rule (issue #2773 ruling): 16x the
     * per-token cap. Individually legal tokens repeated without bound
     * ({@code tiles=0-65536} x2000 is ~131M slots) are a hostile-or-
     * accidental pack OOM in the parser; exceeding the budget refuses
     * the rule whole, fail-closed and named. A single named constant so
     * the interval-representation design can retire it cleanly.
     */
    public static final long MAX_EXPANDED_SLOTS = 1_048_576L;

    /**
     * How many slots {@code tokens} would expand to, counted without
     * expanding: a range inside the per-token cap contributes its span
     * plus one, every other token (single, skip/null, unparseable, or a
     * range wider than the cap collapsing to one SKIP) contributes one.
     */
    public static long expandedSlotCount(List<String> tokens) {
        Objects.requireNonNull(tokens, "tokens");
        long total = 0;
        for (String token : tokens) {
            String s = asciiTrim(token);
            int dash = s.indexOf('-', 1);
            long contribution = 1;
            if (dash > 0) {
                try {
                    int a = parseTileIndex(asciiTrim(s.substring(0, dash)));
                    int b = parseTileIndex(asciiTrim(s.substring(dash + 1)));
                    long span = Math.abs((long) b - (long) a);
                    contribution = span > MAX_RANGE_SPAN ? 1 : span + 1;
                } catch (NumberFormatException ignored) {
                    contribution = 1;
                }
            }
            total += contribution;
        }
        return total;
    }

    /**
     * The named budget refusal for {@code key}'s tokens, or {@code null}
     * when the expansion fits {@link #MAX_EXPANDED_SLOTS}.
     */
    public static String budgetRefusal(String key, List<String> tokens) {
        long count = expandedSlotCount(tokens);
        if (count <= MAX_EXPANDED_SLOTS) {
            return null;
        }
        return key + "= expands to " + count + " slots, exceeding the per-rule budget of "
                + MAX_EXPANDED_SLOTS + " slots";
    }

    private TileRange() {
    }

    /**
     * Expands a token list into slot values; unparseable tokens become SKIP.
     * Fails closed with the named budget diagnostic when the total
     * expansion exceeds {@link #MAX_EXPANDED_SLOTS}, before allocating it.
     */
    public static List<Integer> expand(List<String> tokens) {
        String refusal = budgetRefusal("tiles", tokens);
        if (refusal != null) {
            throw new IllegalArgumentException(refusal);
        }
        List<Integer> out = new ArrayList<>();
        for (String token : tokens) {
            String t = asciiTrim(token);
            // Any case, matching TileRef: <SKIP> is the slot marker, not
            // an unparseable token that merely happens to degrade to SKIP.
            if (t.equalsIgnoreCase("<skip>") || t.equalsIgnoreCase("<null>")
                    || t.equalsIgnoreCase("skip") || t.equalsIgnoreCase("null")) {
                out.add(SKIP);
                continue;
            }
            int dash = t.indexOf('-', 1);
            if (dash > 0) {
                try {
                    int a = parseTileIndex(asciiTrim(t.substring(0, dash)));
                    int b = parseTileIndex(asciiTrim(t.substring(dash + 1)));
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
                out.add(parseTileIndex(t));
            } catch (NumberFormatException e) {
                out.add(SKIP);
            }
        }
        return out;
    }

    /**
     * One tile index: plain digits, with a leading {@code -} only
     * before a non-zero value. {@link Integer#parseInt} alone would
     * also accept a leading {@code +} (and signed zero), landing
     * {@code tiles=+5} / {@code -0} as the plain form even though
     * the grammar writes plain digits; those spellings are garbled
     * and degrade like any other unparseable token. Shared with
     * {@link TileRef}'s numeric-range seat so both expansion sites
     * agree on which tokens are numeric.
     */
    static int parseTileIndex(String s) {
        int start = s.startsWith("-") ? 1 : 0;
        if (start == s.length()) {
            throw new NumberFormatException(s);
        }
        boolean nonZero = false;
        for (int i = start; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < '0' || c > '9') {
                throw new NumberFormatException(s);
            }
            nonZero |= c != '0';
        }
        if (start == 1 && !nonZero) {
            throw new NumberFormatException(s);
        }
        return Integer.parseInt(s);
    }

    /**
     * Parses a {@code weights=} list. An absent list is all 1s; a short
     * list pads with the average of the defined weights (the grammar's
     * expansion, integer division), so trailing tiles keep the pack's
     * intended share instead of dropping to 1. Extra weights are ignored.
     */
    public static int[] weights(List<String> tokens, int slots) {
        Objects.requireNonNull(tokens, "tokens");
        int[] w = new int[Math.max(slots, 0)];
        java.util.Arrays.fill(w, 1);
        int defined = Math.min(tokens.size(), w.length);
        long sum = 0;
        for (int i = 0; i < defined; i++) {
            try {
                w[i] = Math.max(0, Integer.parseInt(asciiTrim(tokens.get(i))));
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

    /**
     * Trims ASCII whitespace only (space/tab/CR/LF/VT/FF), the
     * properties grammar's whitespace. {@link String#trim} also
     * strips every control at or below space, so a control-padded
     * token ({@code tiles=<FS>5}, {@code 0-<GS>3},
     * {@code weights=<FS>5}) landed as the canonical form even
     * though the padding is garbled; it now degrades like any
     * other unparseable token. Shared with {@link TileRef} so both
     * expansion sites agree.
     */
    static String asciiTrim(String s) {
        Objects.requireNonNull(s, "token");
        int start = 0;
        int end = s.length();
        while (start < end && isAsciiWhitespace(s.charAt(start))) {
            start++;
        }
        while (end > start && isAsciiWhitespace(s.charAt(end - 1))) {
            end--;
        }
        return s.substring(start, end);
    }

    private static boolean isAsciiWhitespace(char c) {
        return c == ' ' || c == '\t' || c == '\r' || c == '\n' || c == 0x0B || c == '\f';
    }
}
