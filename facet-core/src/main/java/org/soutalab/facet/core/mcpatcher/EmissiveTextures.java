package org.soutalab.facet.core.mcpatcher;

import java.util.Collection;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * OptiFine emissive textures (#2158): beside a base texture
 * {@code <name>.png} a pack may ship {@code <name>_e.png}, the sheet drawn
 * fullbright over the base wherever the base is drawn. This class owns the
 * pure pairing rule shared by the pack scanner and the atlas binding: an
 * emissive sheet counts only when its base texture sits in the same pack
 * listing, so an unrelated texture whose name merely ends in {@code _e}
 * (or an orphan {@code *_e.png} whose base the pack does not ship) is
 * never paired. A missing or unreadable emissive sheet therefore degrades
 * to the plain base rendering, never to a fabricated glow.
 *
 * <p>Only the default OptiFine suffix {@code _e} is recognised. A pack's
 * {@code emissive.properties} may declare a different suffix; that config
 * stays reported as unsupported by the scanner and its sheets are not
 * paired here.</p>
 */
public final class EmissiveTextures {

    /** The default OptiFine emissive suffix, without the {@code .png} extension. */
    public static final String SUFFIX = "_e";

    private EmissiveTextures() {
    }

    /** Whether {@code path} names an emissive sheet ({@code *_e.png}). */
    public static boolean isEmissivePath(String path) {
        return path != null && path.endsWith(SUFFIX + ".png");
    }

    /** The emissive sheet path belonging to {@code basePath}, or null when it is not a {@code .png}. */
    public static String emissivePathFor(String basePath) {
        if (basePath == null || !basePath.endsWith(".png") || isEmissivePath(basePath)) {
            return null;
        }
        return basePath.substring(0, basePath.length() - ".png".length()) + SUFFIX + ".png";
    }

    /** The base texture path an emissive sheet belongs to, or null when it is not an emissive sheet. */
    public static String basePathFor(String emissivePath) {
        if (!isEmissivePath(emissivePath)) {
            return null;
        }
        return emissivePath.substring(0, emissivePath.length() - (SUFFIX + ".png").length()) + ".png";
    }

    /**
     * Every emissive pair in one pack listing, as a sorted map from base
     * texture path to emissive sheet path. A sheet is paired only when its
     * base is also in {@code paths}; the pairing is purely lexical, so a
     * corrupt sheet still pairs here and is refused later at decode/atlas
     * load time, where the base rendering remains the fallback.
     */
    public static Map<String, String> pairs(Collection<String> paths) {
        // The scanner hands over a List, so membership against `paths`
        // directly is a linear scan per emissive sheet — quadratic in
        // pack size. Index once; a Set input needs no copy.
        Set<String> present = paths instanceof Set<String> set ? set : new HashSet<>(paths);
        Map<String, String> out = new TreeMap<>();
        for (String path : paths) {
            String base = basePathFor(path);
            if (base != null && present.contains(base)) {
                out.put(base, path);
            }
        }
        return Map.copyOf(out);
    }
}
