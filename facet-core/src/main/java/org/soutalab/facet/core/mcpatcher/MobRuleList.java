package org.soutalab.facet.core.mcpatcher;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;

/**
 * Parsed MCPatcher Random Mobs {@code .properties} rule list.
 *
 * <p>Entries are indexed by numeric {@code .N} suffixes in ascending index
 * order. Each entry accepts both {@code skins.N} (MCPatcher primary spelling,
 * preferred when both are present) and {@code textures.N} (OptiFine
 * compatibility spelling), optional {@code weights.N} (defaulting to 1 per
 * skin), optional {@code biomes.N} (normalized to lowercase with whitespace
 * removed), and optional {@code heights.N} (inclusive single-value or
 * {@code min-max} ranges). A skin range spanning more than 65536 collapses
 * to one {@link TileRange#SKIP} slot, mirroring {@link TileRange}, instead
 * of expanding unboundedly during pack scan.</p>
 *
 * <p>When a rule list has zero entries, {@link RandomEntityResolver} falls
 * back to plain uniform selection across all enumerated variants.</p>
 */
public final class MobRuleList {

    public static final MobRuleList EMPTY = new MobRuleList(List.of());

    /** Inclusive vertical height interval {@code [min, max]}. */
    public record HeightRange(int min, int max) {
        public boolean contains(int y) {
            return y >= min && y <= max;
        }
    }

    /** One {@code .N} rule entry in ascending numeric order. */
    public record Entry(
            int index,
            boolean allSkins,
            List<Integer> skins,
            List<Integer> weights,
            Set<String> biomes,
            List<HeightRange> heights) {

        public Entry {
            skins = List.copyOf(skins);
            weights = List.copyOf(weights);
            biomes = Collections.unmodifiableSet(new LinkedHashSet<>(biomes));
            heights = List.copyOf(heights);
        }

        public boolean matchesBiome(String biomeId) {
            if (biomes.isEmpty()) {
                return true;
            }
            if (biomeId == null || biomeId.isBlank()) {
                return false;
            }
            String normalized = normalizeBiome(biomeId);
            if (biomes.contains(normalized)) {
                return true;
            }
            int colon = normalized.indexOf(':');
            if (colon >= 0 && colon + 1 < normalized.length()) {
                return biomes.contains(normalized.substring(colon + 1));
            }
            return false;
        }

        public boolean matchesHeight(int y) {
            if (heights.isEmpty()) {
                return true;
            }
            for (HeightRange range : heights) {
                if (range.contains(y)) {
                    return true;
                }
            }
            return false;
        }

        public boolean matches(String biomeId, int y) {
            return matchesBiome(biomeId) && matchesHeight(y);
        }
    }

    private final List<Entry> entries;

    private MobRuleList(List<Entry> entries) {
        this.entries = List.copyOf(entries);
    }

    public List<Entry> entries() {
        return entries;
    }

    public boolean isEmpty() {
        return entries.isEmpty();
    }

    /** Normalizes a biome identifier: lowercase (root locale) with all whitespace removed. */
    public static String normalizeBiome(String biome) {
        if (biome == null) {
            return "";
        }
        StringBuilder out = new StringBuilder(biome.length());
        for (int i = 0; i < biome.length(); i++) {
            char c = biome.charAt(i);
            if (!Character.isWhitespace(c)) {
                out.append(Character.toLowerCase(c));
            }
        }
        return out.toString();
    }

    public static MobRuleList parse(McPatcherProperties props) {
        if (props == null || props.asMap().isEmpty()) {
            return EMPTY;
        }
        TreeSet<Integer> indices = new TreeSet<>();
        for (String key : props.asMap().keySet()) {
            int dot = key.lastIndexOf('.');
            if (dot <= 0 || dot + 1 >= key.length()) {
                continue;
            }
            String prefix = key.substring(0, dot);
            if (!prefix.equals("skins") && !prefix.equals("textures")) {
                continue;
            }
            Integer n = parseNonNegativeInt(key.substring(dot + 1));
            if (n != null) {
                indices.add(n);
            }
        }
        if (indices.isEmpty()) {
            return EMPTY;
        }

        List<Entry> parsed = new ArrayList<>(indices.size());
        for (int n : indices) {
            String suffix = "." + n;
            // skins.N takes precedence over textures.N when both are present.
            List<String> skinTokens = props.tokens("skins" + suffix);
            if (skinTokens.isEmpty()) {
                skinTokens = props.tokens("textures" + suffix);
            }
            if (skinTokens.isEmpty()) {
                continue;
            }
            boolean allSkins = false;
            List<Integer> skins = new ArrayList<>();
            for (String token : skinTokens) {
                String lower = token.toLowerCase(Locale.ROOT);
                if (lower.equals("*") || lower.equals("all") || lower.equals("any")) {
                    allSkins = true;
                    break;
                }
                parseSkinToken(token, skins);
            }
            if (!allSkins && skins.isEmpty()) {
                continue;
            }

            List<Integer> weights = parseWeights(props.tokens("weights" + suffix));
            Set<String> biomes = parseBiomes(props.tokens("biomes" + suffix));
            List<HeightRange> heights = parseHeights(props.tokens("heights" + suffix));
            parsed.add(new Entry(n, allSkins, allSkins ? List.of() : skins, weights, biomes, heights));
        }
        return parsed.isEmpty() ? EMPTY : new MobRuleList(parsed);
    }

    private static void parseSkinToken(String token, List<Integer> out) {
        int dash = token.indexOf('-');
        if (dash > 0 && dash + 1 < token.length()) {
            Integer start = parsePositiveInt(token.substring(0, dash));
            Integer end = parsePositiveInt(token.substring(dash + 1));
            if (start != null && end != null) {
                long span = Math.abs((long) end - (long) start);
                if (span > 65_536L) {
                    // Mirror TileRange: one sentinel slot keeps weights.N
                    // alignment for later tokens; the resolver treats it as
                    // an out-of-range skin and falls back to the base texture.
                    out.add(TileRange.SKIP);
                    return;
                }
                int step = start <= end ? 1 : -1;
                for (int v = start; ; v += step) {
                    out.add(v);
                    if (v == end) {
                        break;
                    }
                }
            }
            return;
        }
        Integer single = parsePositiveInt(token);
        if (single != null) {
            out.add(single);
        }
    }

    private static List<Integer> parseWeights(List<String> tokens) {
        if (tokens.isEmpty()) {
            return List.of();
        }
        List<Integer> out = new ArrayList<>(tokens.size());
        for (String token : tokens) {
            try {
                int w = Integer.parseInt(token.trim());
                out.add(Math.max(0, w));
            } catch (NumberFormatException ignored) {
                // Skip non-numeric weight tokens.
            }
        }
        return out;
    }

    private static Set<String> parseBiomes(List<String> tokens) {
        if (tokens.isEmpty()) {
            return Set.of();
        }
        Set<String> out = new LinkedHashSet<>();
        for (String token : tokens) {
            String norm = normalizeBiome(token);
            if (!norm.isEmpty()) {
                out.add(norm);
            }
        }
        return out;
    }

    private static List<HeightRange> parseHeights(List<String> tokens) {
        if (tokens.isEmpty()) {
            return List.of();
        }
        List<HeightRange> out = new ArrayList<>(tokens.size());
        for (String token : tokens) {
            // Find '-' separator after index 0 so negative min values like "-10-20" parse cleanly.
            int dash = token.indexOf('-', 1);
            if (dash > 0 && dash + 1 < token.length()) {
                Integer a = parseSignedInt(token.substring(0, dash));
                Integer b = parseSignedInt(token.substring(dash + 1));
                if (a != null && b != null) {
                    out.add(new HeightRange(Math.min(a, b), Math.max(a, b)));
                }
            } else {
                Integer single = parseSignedInt(token);
                if (single != null) {
                    out.add(new HeightRange(single, single));
                }
            }
        }
        return out;
    }

    private static Integer parseNonNegativeInt(String s) {
        Integer v = parseSignedInt(s);
        return v != null && v >= 0 ? v : null;
    }

    private static Integer parsePositiveInt(String s) {
        Integer v = parseSignedInt(s);
        return v != null && v >= 1 ? v : null;
    }

    private static Integer parseSignedInt(String s) {
        try {
            return Integer.parseInt(s.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
