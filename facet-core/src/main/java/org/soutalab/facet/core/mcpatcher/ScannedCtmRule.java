package org.soutalab.facet.core.mcpatcher;

import java.util.List;

/**
 * A {@link CtmRule} plus the consumer-side data the grammar record does
 * not carry: the expanded tile refs (names, not just indices), the
 * {@code repeat} pattern size, and the match target inferred from the
 * file name when the rule itself names none.
 *
 * <p>Match precedence follows the grammar: tile-based entries are
 * checked before block-based ones, and the first matching rule in
 * alphabetical file order wins (the scanner emits rules in that
 * order).</p>
 */
public record ScannedCtmRule(
        CtmRule rule,
        List<TileRef> tiles,
        int repeatWidth,
        int repeatHeight,
        List<String> inferredMatchBlocks,
        String propertiesPath) {

    /** Block names this rule can match: explicit first, inferred only when the rule names none. */
    public List<String> effectiveMatchBlocks() {
        if (!rule.matchBlocks().isEmpty()) {
            return rule.matchBlocks();
        }
        return inferredMatchBlocks;
    }

    public boolean matchesTile(String tileName) {
        return tileName != null && containsName(rule.matchTiles(), tileName);
    }

    public boolean matchesBlock(String blockName) {
        return blockName != null && containsName(effectiveMatchBlocks(), blockName);
    }

    /**
     * Name comparison tolerant of the grammar's spellings: an entry
     * matches when it equals the candidate, or when both reduce to the
     * same bare name after stripping a {@code namespace:} prefix and a
     * {@code :property=value...} suffix.
     */
    static boolean containsName(List<String> entries, String candidate) {
        String wanted = bareName(candidate);
        for (String e : entries) {
            if (e.equals(candidate) || bareName(e).equals(wanted)) {
                return true;
            }
        }
        return false;
    }

    static String bareName(String s) {
        String t = s;
        int colon = t.indexOf(':');
        if (colon >= 0) {
            // namespace:name[:props] — drop the namespace, then any props suffix.
            t = t.substring(colon + 1);
            int props = t.indexOf(':');
            if (props >= 0) {
                t = t.substring(0, props);
            }
        }
        return t;
    }
}
