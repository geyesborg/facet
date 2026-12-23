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
        return new Resolution(List.copyOf(out), null);
    }

    /** The numeric id a bare or {@code minecraft:}-prefixed token names, else null. */
    static Integer numericId(String token) {
        String t = asciiLower(asciiTrim(token));
        if (t.startsWith("minecraft:")) {
            t = t.substring("minecraft:".length());
        }
        if (t.isEmpty() || !t.chars().allMatch(LegacyNumericIdResolver::isAsciiDigit)) {
            return null;
        }
        try {
            return Integer.parseInt(t);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * Whether a token is written as a numeric id in a form {@link #numericId}
     * cannot read exactly: metadata folded in ({@code 20:5}, and the same
     * form with further numeric segments, {@code 20:5:6}), a signed id
     * ({@code -20}, {@code +20}), or an id past {@code int} range. Such a token names no registry entry
     * as written, so it refuses by name rather than installing dead.
     */
    static boolean isNumericForm(String token) {
        String t = asciiLower(asciiTrim(token));
        if (t.startsWith("minecraft:")) {
            t = t.substring("minecraft:".length());
        }
        String[] seg = t.split(":", -1);
        String head = stripSign(seg[0]);
        if (head.isEmpty() || !head.chars().allMatch(LegacyNumericIdResolver::isAsciiDigit)) {
            return false;
        }
        if (seg.length >= 2) {
            // Folded metadata refuses by name (20:5); extra numeric
            // segments (20:5:6, minecraft:20:5:6) are the same form
            // with more folded in, so they refuse too instead of
            // passing through as a named token that installs dead.
            // A non-numeric segment (20:foo, 20:5:foo, modid:20)
            // keeps the named-token reading.
            for (int i = 1; i < seg.length; i++) {
                String meta = stripSign(seg[i]);
                if (meta.isEmpty()
                        || !meta.chars().allMatch(LegacyNumericIdResolver::isAsciiDigit)) {
                    return false;
                }
            }
            return true;
        }
        return numericId(token) == null;
    }

    // The minecraft: prefix is a fixed ASCII spelling recognised in
    // any ASCII case. String.toLowerCase also folds the Kelvin sign
    // to k, so a minecraf\u212a:20 token resolved as minecraft:20
    // (and its signed/metadata forms refused as canonical) instead
    // of passing through as a named token like any other differing
    // namespace. Lower-case ASCII only.
    private static String asciiLower(String text) {
        StringBuilder out = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            out.append(c >= 'A' && c <= 'Z' ? (char) (c + ('a' - 'A')) : c);
        }
        return out.toString();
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

    private static String stripSign(String s) {
        return s.startsWith("-") || s.startsWith("+") ? s.substring(1) : s;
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
