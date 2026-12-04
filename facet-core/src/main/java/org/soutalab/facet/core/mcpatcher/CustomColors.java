package org.soutalab.facet.core.mcpatcher;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * MCPatcher Custom Colors (MP-5, q-facet-v041-0044): the parsed
 * {@code color.properties} plus the pack colormaps, and the biome
 * colour resolution the terrain/item colour paths consult instead of
 * the vanilla tables.
 *
 * <p>Grammar (OptiFine {@code color.properties} form, the form real
 * 1.12.2 packs ship):</p>
 * <ul>
 *   <li>{@code grass}, {@code foliage}, {@code water}, {@code sky},
 *       {@code fog} — one fixed hex colour for the whole game.</li>
 *   <li>{@code grass.palette}, {@code foliage.palette},
 *       {@code water.palette} — path of the colormap PNG that
 *       replaces the vanilla table for that channel.</li>
 *   <li>{@code grass.<biome>}, {@code foliage.<biome>},
 *       {@code water.<biome>} — a fixed hex colour that wins over the
 *       colormap for that biome (biome name without namespace,
 *       lower case).</li>
 * </ul>
 *
 * <p>Resolution order per channel: per-biome fixed colour, then the
 * pack colormap sampled by climate, then the channel's fixed colour,
 * then the caller's vanilla fallback. Colormap pixel data is supplied
 * by the loader (PNG decode lives outside facet-core).</p>
 */
public final class CustomColors {

    public enum Channel {
        GRASS("grass"), FOLIAGE("foliage"), WATER("water");

        final String key;

        Channel(String key) {
            this.key = key;
        }
    }

    private final Map<Channel, Integer> fixed = new HashMap<>();
    private final Map<Channel, String> palettePaths = new HashMap<>();
    private final Map<Channel, Map<String, Integer>> biomeFixed = new HashMap<>();
    private final Map<Channel, Colormap> palettes = new HashMap<>();
    private Integer sky;
    private Integer fog;

    private CustomColors() {}

    public static CustomColors parse(McPatcherProperties props) {
        CustomColors out = new CustomColors();
        for (Channel channel : Channel.values()) {
            Integer colour = parseHex(props.get(channel.key));
            if (colour != null) {
                out.fixed.put(channel, colour);
            }
            String palette = props.get(channel.key + ".palette");
            if (palette != null && !palette.isBlank()) {
                out.palettePaths.put(channel, palette.trim());
            }
            Map<String, Integer> perBiome = new HashMap<>();
            for (Map.Entry<String, java.util.List<String>> e : props.asMap().entrySet()) {
                String prefix = channel.key + ".";
                if (!e.getKey().startsWith(prefix) || e.getKey().equals(channel.key + ".palette")) {
                    continue;
                }
                if (e.getValue().isEmpty()) {
                    continue;
                }
                Integer biomeColour = parseHex(e.getValue().get(e.getValue().size() - 1));
                if (biomeColour != null) {
                    perBiome.put(e.getKey().substring(prefix.length()).toLowerCase(Locale.ROOT), biomeColour);
                }
            }
            if (!perBiome.isEmpty()) {
                out.biomeFixed.put(channel, perBiome);
            }
        }
        out.sky = parseHex(props.get("sky"));
        out.fog = parseHex(props.get("fog"));
        return out;
    }

    /** Hex colour: {@code RRGGBB} or {@code #RRGGBB}; null when absent or garbled. */
    static Integer parseHex(String s) {
        if (s == null) {
            return null;
        }
        String t = s.trim();
        if (t.startsWith("#")) {
            t = t.substring(1);
        }
        if (t.length() != 6) {
            return null;
        }
        try {
            return Integer.parseInt(t, 16);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** The colormap path a pack declared for a channel, or null. */
    public String palettePath(Channel channel) {
        return palettePaths.get(channel);
    }

    /** Supplies the decoded colormap for a channel (loader side). */
    public void installPalette(Channel channel, Colormap colormap) {
        if (colormap != null) {
            palettes.put(channel, colormap);
        }
    }

    /**
     * The effective RGB colour for a channel in a biome.
     * {@code biomeName} may carry a namespace; {@code vanillaFallback}
     * is returned untouched when the pack says nothing about the
     * channel.
     */
    public int resolve(Channel channel, String biomeName, double temperature, double rainfall,
                       int vanillaFallback) {
        Map<String, Integer> perBiome = biomeFixed.get(channel);
        if (perBiome != null && biomeName != null) {
            String name = biomeName.toLowerCase(Locale.ROOT);
            int colon = name.indexOf(':');
            if (colon >= 0) {
                name = name.substring(colon + 1);
            }
            Integer colour = perBiome.get(name);
            if (colour != null) {
                return colour;
            }
        }
        Colormap palette = palettes.get(channel);
        if (palette != null) {
            return palette.colorAt(temperature, rainfall);
        }
        Integer colour = fixed.get(channel);
        return colour != null ? colour : vanillaFallback;
    }

    public Integer sky() {
        return sky;
    }

    public Integer fog() {
        return fog;
    }

    public boolean isEmpty() {
        return fixed.isEmpty() && palettePaths.isEmpty() && biomeFixed.isEmpty()
                && sky == null && fog == null;
    }
}
