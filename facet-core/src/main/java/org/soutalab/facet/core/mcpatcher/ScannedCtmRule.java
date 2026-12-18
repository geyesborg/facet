package org.soutalab.facet.core.mcpatcher;

import java.util.List;

/**
 * A {@link CtmRule} plus the consumer-side data the grammar record does
 * not carry: the expanded tile refs (names, not just indices), the
 * {@code repeat} pattern size, and the match target inferred from the
 * file name when the rule itself names none.
 *
 * <p>Match precedence follows the grammar: tile-based entries are
 * checked before block-based ones, and within each the highest
 * {@code weight=} wins, alphabetical file order on a tie (the scanner
 * emits rules in that order; {@link CtmResolver} applies the weight).</p>
 */
public record ScannedCtmRule(
        CtmRule rule,
        List<TileRef> tiles,
        int repeatWidth,
        int repeatHeight,
        List<String> inferredMatchBlocks,
        String propertiesPath,
        List<Integer> metadata,
        boolean cutoutOverlay,
        boolean verticalFirst) {

    public ScannedCtmRule(CtmRule rule, List<TileRef> tiles, int repeatWidth, int repeatHeight,
                          List<String> inferredMatchBlocks, String propertiesPath) {
        this(rule, tiles, repeatWidth, repeatHeight, inferredMatchBlocks, propertiesPath, List.of(), false, false);
    }

    public ScannedCtmRule withTiles(List<TileRef> replacement) {
        return new ScannedCtmRule(rule, replacement, repeatWidth, repeatHeight,
                inferredMatchBlocks, propertiesPath, metadata, cutoutOverlay, verticalFirst);
    }

    /** Block names this rule can match: explicit first, inferred only when the rule names none. */
    public List<String> effectiveMatchBlocks() {
        if (!rule.matchBlocks().isEmpty()) {
            return rule.matchBlocks();
        }
        return inferredMatchBlocks;
    }

    public boolean matchesTile(String tileName) {
        if (tileName == null) {
            return false;
        }
        List<String> entries = rule.matchTiles();
        if (entries.isEmpty() && effectiveMatchBlocks().isEmpty() && propertiesPath.endsWith(".properties")) {
            entries = List.of(propertiesPath.substring(propertiesPath.lastIndexOf('/') + 1,
                    propertiesPath.length() - ".properties".length()));
        }
        String sprite = namespaced(tileName);
        for (String entry : entries) {
            String name = entry.endsWith(".png") ? entry.substring(0, entry.length() - 4) : entry;
            name = namespaced(name);
            int colon = name.indexOf(':');
            String namespace = name.substring(0, colon + 1);
            String path = name.substring(colon + 1);
            if (path.startsWith("textures/")) {
                path = path.substring(9);
            }
            if ((namespace + path).equals(sprite) || (namespace + "blocks/" + path).equals(sprite)) {
                return true;
            }
        }
        return false;
    }

    public boolean matchesBlock(String blockName) {
        if (blockName == null) {
            return false;
        }
        String candidate = namespaced(blockName);
        for (String entry : effectiveMatchBlocks()) {
            if (namespaced(entry).equals(candidate)) {
                return true;
            }
        }
        return false;
    }

    private static String namespaced(String name) {
        return name.indexOf(':') < 0 ? "minecraft:" + name : name;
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
