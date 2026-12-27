package org.soutalab.facet.core.mcpatcher;

import java.util.ArrayList;
import java.util.List;

/**
 * The one shared resolver for legacy numeric block/item ids (#2768).
 *
 * <p>Era packs name targets by numeric id ({@code matchBlocks=20},
 * {@code items=311}, {@code block20.properties}); 1.12.2 is the last era
 * where those ids mean anything, and the registry they index is the live
 * one, so resolution is exact rather than heuristic. The forge seat
 * supplies registry names from the running game; this core seat owns the
 * token grammar and the scan-time rewriting shared by the CIT, CTM and
 * filename forms, so the three cannot drift apart again.</p>
 *
 * <p>Metadata/damage is not part of the token: era grammar carries it in
 * the separate {@code metadata=} / {@code damage=} keys, which keep their
 * existing seats. A token that folds metadata in ({@code 20:5}) has no era
 * reading and refuses by name instead of resolving approximately.</p>
 */
public interface LegacyNumericIdResolver {

    /** Registry name for a numeric block id, or null when it does not resolve. */
    String blockName(int id);

    /** Registry name for a numeric item id, or null when it does not resolve. */
    String itemName(int id);

    /** No registry behind the scan: every numeric token refuses by name. */
    LegacyNumericIdResolver NONE = new LegacyNumericIdResolver() {
        @Override public String blockName(int id) { return null; }
        @Override public String itemName(int id) { return null; }
    };

    /** Resolved tokens, or the first token that refused (then {@code tokens} is empty). */
    record Resolution(List<String> tokens, String refusedToken) {

        public Resolution {
            // Freeze the tokens at construction: resolve() already
            // copied its working list, but the record is public (a
            // nested type of this interface), so a direct caller
            // retained its live list and tokens() handed that same
            // mutable table back out - producer or holder writes
            // after construction moved the result (and its
            // equality/hash) the scanner installs from. List.copyOf
            // keeps token order and refuses a null list or token
            // here instead of faulting the install.
            tokens = List.copyOf(tokens);
            // The two halves are exclusive: resolve() answers either the
            // rewritten tokens or the first refused token with an empty
            // list, and the scanner branches on refusedToken alone -
            // non-null skips the file and discards tokens, null installs
            // them. A directly built refusal still carrying tokens
            // therefore files a result no reader can answer consistently
            // (the tokens look installable, the refusal says skip), and
            // a blank refused token names nothing for the refusal
            // message. Refuse both here, where the result freezes;
            // every shape resolve() itself produces stays legal.
            if (refusedToken != null && refusedToken.isBlank()) {
                throw new IllegalArgumentException(
                        "Resolution refusedToken must name the refused token, got blank");
            }
            if (refusedToken != null && !tokens.isEmpty()) {
                throw new IllegalArgumentException(
                        "Resolution refusing '" + refusedToken + "' must carry no tokens, got "
                                + tokens);
            }
        }
    }

    /**
     * Rewrites numeric tokens in {@code tokens} to registry names at scan
     * time; named tokens pass through verbatim. The first numeric token
     * that does not resolve refuses the whole list by name.
     */
    static Resolution resolve(List<String> tokens, boolean item, LegacyNumericIdResolver resolver) {
        List<String> out = new ArrayList<>(tokens.size());
        for (String token : tokens) {
            Integer id = numericId(token);
            if (id == null) {
                if (isNumericForm(token)) {
                    return new Resolution(List.of(), token);
                }
                out.add(token);
                continue;
            }
            String name = resolver == null ? null
                    : item ? resolver.itemName(id) : resolver.blockName(id);
            // ASCII blank only: String.isBlank also reads Unicode
            // whitespace and the FS-GS-RS-US controls as blank, so a
            // registry name made only of those refused the token by
            // name instead of passing its literal name through (which
            // then misses like any other differing name), matching the
            // ASCII token trim below.
            if (name == null || asciiTrim(name).isEmpty()) {
                return new Resolution(List.of(), token);
            }
            out.add(name);
        }
        return new Resolution(out, null);
    }

    /** The numeric id a bare or {@code minecraft:}-prefixed token names, else null. */
    static Integer numericId(String token) {
        // Scan the token in place, as isNumericForm below already
        // does: the old reading trimmed a copy, lower-cased a second
        // copy and stripped the prefix into a third, for every token
        // resolve() checks - named tokens included, which are the
        // common case and never resolve numerically. The rulings are
        // that reading's exactly, on bounds: the same ASCII trim, the
        // same ASCII-case minecraft: prefix (a Kelvin-sign spelling
        // still differs), then one or more ASCII digits and nothing
        // else, with an id past int range reading as no id.
        int start = 0;
        int end = token.length();
        while (start < end && isAsciiWhitespace(token.charAt(start))) {
            start++;
        }
        while (end > start && isAsciiWhitespace(token.charAt(end - 1))) {
            end--;
        }
        if (hasMinecraftPrefix(token, start, end)) {
            start += "minecraft:".length();
        }
        if (start == end) {
            return null;
        }
        long id = 0;
        for (int i = start; i < end; i++) {
            char c = token.charAt(i);
            if (!isAsciiDigit(c)) {
                return null;
            }
            id = id * 10 + (c - '0');
            if (id > Integer.MAX_VALUE) {
                return null;
            }
        }
        return (int) id;
    }

    /**
     * Whether a token is written as a numeric id in a form {@link #numericId}
     * cannot read exactly: metadata folded in ({@code 20:5}, and the same
     * form with further numeric segments, {@code 20:5:6}), a signed id
     * ({@code -20}, {@code +20}), or an id past {@code int} range. Such a token names no registry entry
     * as written, so it refuses by name rather than installing dead.
     */
    static boolean isNumericForm(String token) {
        // Scan the token in place: the old reading lower-cased a copy,
        // trimmed a second copy and split it into a segment array with
        // a substring per segment, for every token numericId could not
        // read. The rulings are that reading's exactly, on bounds: the
        // same ASCII trim, the same ASCII-case minecraft: prefix (a
        // Kelvin-sign spelling still differs), and each colon segment
        // an optional sign over one or more ASCII digits.
        int start = 0;
        int end = token.length();
        while (start < end && isAsciiWhitespace(token.charAt(start))) {
            start++;
        }
        while (end > start && isAsciiWhitespace(token.charAt(end - 1))) {
            end--;
        }
        if (hasMinecraftPrefix(token, start, end)) {
            start += "minecraft:".length();
        }
        // Folded metadata refuses by name (20:5); extra numeric
        // segments (20:5:6, minecraft:20:5:6) are the same form
        // with more folded in, so they refuse too instead of
        // passing through as a named token that installs dead.
        // A non-numeric segment (20:foo, 20:5:foo, modid:20)
        // keeps the named-token reading.
        boolean sawColon = false;
        int segmentStart = start;
        for (int i = start; i <= end; i++) {
            if (i == end || token.charAt(i) == ':') {
                if (!isSignedDigits(token, segmentStart, i)) {
                    return false;
                }
                if (i < end) {
                    sawColon = true;
                }
                segmentStart = i + 1;
            }
        }
        if (sawColon) {
            return true;
        }
        return numericId(token) == null;
    }

    // The minecraft: prefix on bounds, ASCII case only: folding A-Z
    // and nothing else, so the Kelvin sign (which String.toLowerCase
    // folds to k) still reads as a differing namespace.
    private static boolean hasMinecraftPrefix(String token, int start, int end) {
        String prefix = "minecraft:";
        if (end - start < prefix.length()) {
            return false;
        }
        for (int i = 0; i < prefix.length(); i++) {
            char c = token.charAt(start + i);
            if (c >= 'A' && c <= 'Z') {
                c = (char) (c + ('a' - 'A'));
            }
            if (c != prefix.charAt(i)) {
                return false;
            }
        }
        return true;
    }

    // One colon segment on bounds: an optional sign, then one or
    // more ASCII digits and nothing else. An empty or sign-only
    // segment is not numeric, as the split reading ruled.
    private static boolean isSignedDigits(String token, int start, int end) {
        int i = start;
        if (i < end && (token.charAt(i) == '-' || token.charAt(i) == '+')) {
            i++;
        }
        if (i == end) {
            return false;
        }
        for (; i < end; i++) {
            if (!isAsciiDigit(token.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    // Era ids are ASCII digits: Character.isDigit and Integer.parseInt
    // both read non-ASCII digits, so an id written with Arabic-Indic
    // or fullwidth digits resolved to the canonical registry name
    // (and its signed/metadata forms refused by name as if canonical)
    // instead of passing through as a named token like a control- or
    // em-space-padded id already does.
    private static boolean isAsciiDigit(int c) {
        return c >= '0' && c <= '9';
    }

    // Properties whitespace is ASCII: String.trim also strips the
    // FS-GS-RS-US controls and every control at or below space, so a
    // numeric token padded with one (a properties unicode escape
    // decodes to it, and the token layers above now leave it in
    // place) resolved to the registry name as if canonical, and a
    // control-padded signed/metadata form refused by name as if
    // canonical. Strip space/tab/CR/LF/VT/FF only; control padding
    // stays in the token and it passes through as a named token,
    // like an em-space pad already does.
    private static String asciiTrim(String text) {
        int start = 0;
        int end = text.length();
        while (start < end && isAsciiWhitespace(text.charAt(start))) {
            start++;
        }
        while (end > start && isAsciiWhitespace(text.charAt(end - 1))) {
            end--;
        }
        return text.substring(start, end);
    }

    private static boolean isAsciiWhitespace(char c) {
        return c == ' ' || c == '\t' || c == '\n' || c == '\r'
                || c == '\u000B' || c == '\f';
    }
}
