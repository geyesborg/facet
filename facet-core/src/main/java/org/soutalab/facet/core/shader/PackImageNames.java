/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 */
package org.soutalab.facet.core.shader;

/**
 * The Iris storage-image spellings of the frame's render targets and their
 * canonical target names. A pack program that writes a target through an
 * image unit declares it under the image spelling - {@code colorimg<N>} for
 * {@code colortex<N>} (N in 0..15) and {@code shadowcolorimg<N>} for
 * {@code shadowcolor<N>} (N in 0..7) - while the frame owns the target only
 * under the canonical spelling. Every name consumer (the compiler's pass
 * graph edges, the executor's binding tables) must resolve through
 * {@link #canonical(String)}: an unmapped {@code colorimg0} matches no
 * target, no custom image and no texture, and the binding silently falls to
 * a 1x1 placeholder whose stores go nowhere (shadow hunt H2-04).
 * <p>
 * Spellings outside the defined ranges are not image spellings at all and
 * pass through unchanged, so a pack texture that happens to share the prefix
 * keeps its own name.
 */
public final class PackImageNames {

    /** Highest index of the {@code colorimg} family (Iris: colorimg0..15). */
    public static final int MAX_COLOR_IMAGE_INDEX = 15;
    /** Highest index of the {@code shadowcolorimg} family (Iris: shadowcolorimg0..7). */
    public static final int MAX_SHADOW_COLOR_IMAGE_INDEX = 7;

    private PackImageNames() {
    }

    /**
     * The canonical render-target name for {@code name}: the target spelling
     * for an in-range storage-image spelling, {@code name} itself otherwise
     * (including {@code null}).
     */
    public static String canonical(String name) {
        if (name == null) {
            return null;
        }
        String mapped = mapPrefixed(name, "shadowcolorimg", "shadowcolor",
                MAX_SHADOW_COLOR_IMAGE_INDEX);
        if (mapped != null) {
            return mapped;
        }
        mapped = mapPrefixed(name, "colorimg", "colortex", MAX_COLOR_IMAGE_INDEX);
        return mapped != null ? mapped : name;
    }

    /** Whether {@code name} is an in-range storage-image spelling. */
    public static boolean isStorageImageSpelling(String name) {
        return name != null && !name.equals(canonical(name));
    }

    private static String mapPrefixed(String name, String prefix, String targetPrefix,
                                      int maxIndex) {
        if (!name.startsWith(prefix)) {
            return null;
        }
        String digits = name.substring(prefix.length());
        if (digits.isEmpty() || digits.length() > 2) {
            return null;
        }
        for (int i = 0; i < digits.length(); i++) {
            if (!Character.isDigit(digits.charAt(i))) {
                return null;
            }
        }
        int index = Integer.parseInt(digits);
        return index <= maxIndex ? targetPrefix + index : null;
    }
}
