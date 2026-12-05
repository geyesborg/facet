package org.soutalab.facet.core.mcpatcher;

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
        if (rule == null || rule.texture() == null || rule.texture().isBlank()) {
            return null;
        }
        String base = rule.texture().trim();
        if (base.endsWith(".png")) {
            base = base.substring(0, base.length() - ".png".length());
        }
        String suffix = "_layer_" + layer;
        if (base.endsWith("_layer_1") || base.endsWith("_layer_2")) {
            base = base.substring(0, base.length() - "_layer_1".length()) + suffix;
        } else {
            base = base + suffix;
        }
        if (overlay) {
            base = base + "_overlay";
        }
        return base + ".png";
    }
}
