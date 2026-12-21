package org.soutalab.facet.core.mcpatcher;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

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
            if (name == null || name.isBlank()) {
                return new Resolution(List.of(), token);
            }
            out.add(name);
        }
        return new Resolution(List.copyOf(out), null);
    }

    /** The numeric id a bare or {@code minecraft:}-prefixed token names, else null. */
    static Integer numericId(String token) {
        String t = token.trim().toLowerCase(Locale.ROOT);
        if (t.startsWith("minecraft:")) {
            t = t.substring("minecraft:".length());
        }
        if (t.isEmpty() || !t.chars().allMatch(Character::isDigit)) {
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
     * cannot read exactly: metadata folded in ({@code 20:5}), a signed id
     * ({@code -20}, {@code +20}), or an id past {@code int} range. Such a token names no registry entry
     * as written, so it refuses by name rather than installing dead.
     */
    static boolean isNumericForm(String token) {
        String t = token.trim().toLowerCase(Locale.ROOT);
        if (t.startsWith("minecraft:")) {
            t = t.substring("minecraft:".length());
        }
        String[] seg = t.split(":", -1);
        if (seg.length > 2) {
            return false;
        }
        String head = stripSign(seg[0]);
        if (head.isEmpty() || !head.chars().allMatch(Character::isDigit)) {
            return false;
        }
        if (seg.length == 2) {
            String meta = stripSign(seg[1]);
            return !meta.isEmpty() && meta.chars().allMatch(Character::isDigit);
        }
        return numericId(token) == null;
    }

    private static String stripSign(String s) {
        return s.startsWith("-") || s.startsWith("+") ? s.substring(1) : s;
    }
}
