package org.soutalab.facet.core.mcpatcher;

import java.util.Map;

/**
 * Armor texture replacement seat for CIT (q-facet-v041-0045).
 *
 * <p>An armor rule's {@code texture} names the replacement sheet set;
 * the live renderer asks for one layer of one material at a time.
 * Following the OptiFine layout, a base name expands to
 * {@code <base>_layer_1.png} / {@code <base>_layer_2.png}, and
 * leather additionally has the {@code _overlay} variants worn over the
 * dyed base. When the rule's texture already ends in a layer suffix
 * it is used verbatim for that layer and the sibling layer is derived
 * by swapping the suffix.</p>
 *
 * <p>The base name is resolved against the rule's properties path
 * like every other McPatcher texture reference (bare names beside the
 * {@code .properties}, {@code ./} relative, {@code ~/} under the
 * mcpatcher/optifine root, {@code /} and slash paths under the
 * namespace, full {@code namespace:path} verbatim) and returned as a
 * {@code namespace:path} resource location, which is what the armor
 * renderer asks the item for. Returning the raw pack spelling made
 * every normal form miss: {@code texture=diamond} became
 * {@code minecraft:diamond_layer_1.png} instead of the sheet beside
 * the rule. A traversal outside the pack resolves to null, keeping
 * the vanilla sheet.</p>
 */
public final class CitArmorTextures {

    private CitArmorTextures() {}

    /** Sheet 1: helmet, chestplate and boots. */
    public static final int LAYER_MAIN = 1;
    /** Sheet 2: leggings. */
    public static final int LAYER_LEGGINGS = 2;

    /**
     * The texture path for one armor layer, or null when the rule has
     * no texture. {@code layer} is {@link #LAYER_MAIN} or
     * {@link #LAYER_LEGGINGS}; {@code overlay} selects the leather
     * overlay variant.
     */
    public static String textureFor(CitRule rule, int layer, boolean overlay) {
        if (rule == null) {
            return null;
        }
        // A named texture.<material>_layer_N[_overlay] sheet wins for its
        // seat; its value already names the sheet file, so no layer suffix
        // is derived. Refusal guarantees at most one material per seat.
        String seat = "layer_" + layer + (overlay ? "_overlay" : "");
        if (rule.layerTextures() != null) {
            for (Map.Entry<String, String> e : rule.layerTextures().entrySet()) {
                if (seat.equals(CitRule.layerKey(e.getKey()))) {
                    return resolveSheet(e.getValue(), rule.sourceName());
                }
            }
        }
        if (rule.texture() == null || rule.texture().isBlank()) {
            return null;
        }
        String base = rule.texture().trim();
        String extension = pngExtension(base);
        if (extension != null) {
            base = base.substring(0, base.length() - extension.length());
        } else {
            extension = ".png";
        }
        String resolved = SkyLayer.resolveSource(base,
                rule.sourceName() == null ? "" : rule.sourceName());
        if (resolved == null) {
            return null;
        }
        base = toResourceLocation(resolved);
        String suffix = "_layer_" + layer;
        if (base.endsWith("_layer_1") || base.endsWith("_layer_2")) {
            base = base.substring(0, base.length() - "_layer_1".length()) + suffix;
        } else {
            base = base + suffix;
        }
        if (overlay) {
            base = base + "_overlay";
        }
        return base + extension;
    }


    /** Resolve one named sheet value verbatim (no layer suffix derived). */
    private static String resolveSheet(String value, String sourceName) {
        String base = value.trim();
        String extension = pngExtension(base);
        if (extension != null) {
            base = base.substring(0, base.length() - extension.length());
        } else {
            extension = ".png";
        }
        String resolved = SkyLayer.resolveSource(base, sourceName == null ? "" : sourceName);
        return resolved == null ? null : toResourceLocation(resolved) + extension;
    }

    /**
     * The author's {@code .png} extension spelling ({@code .png},
     * {@code .PNG}, ...), or null when the name carries none. Windows
     * packs ship uppercase extensions; derived sheets keep that
     * spelling, as in {@code TileRef} and {@code EmissiveTextures}.
     */
    private static String pngExtension(String name) {
        int start = name.length() - ".png".length();
        return start >= 0 && name.regionMatches(true, start, ".png", 0, ".png".length())
                ? name.substring(start)
                : null;
    }

    /** {@code assets/<namespace>/<path>} → {@code <namespace>:<path>}. */
    private static String toResourceLocation(String resolved) {
        String[] seg = resolved.split("/", 3);
        if (seg.length == 3 && "assets".equals(seg[0])) {
            return seg[1] + ":" + seg[2];
        }
        return "minecraft:" + resolved;
    }
}
