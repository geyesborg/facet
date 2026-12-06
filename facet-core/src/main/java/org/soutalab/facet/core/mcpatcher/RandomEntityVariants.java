package org.soutalab.facet.core.mcpatcher;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Predicate;

/**
 * Pure variant enumeration and alternative {@code .properties} fallback
 * rules for MCPatcher Random Entities.
 *
 * <p>No I/O lives here: callers inject an existence predicate so the
 * enumeration and fallback rules stay contract-testable in isolation.</p>
 */
public final class RandomEntityVariants {

    private static final String PNG_SUFFIX = ".png";
    private static final String PROPERTIES_SUFFIX = ".properties";

    /**
     * MCPatcher auxiliary texture suffixes stripped when falling back from
     * an auxiliary entity layer's missing {@code .properties} file to its
     * parent mob's {@code .properties} file.
     */
    private static final List<String> FALLBACK_SUFFIXES = List.of(
            "_eyes",
            "_overlay",
            "_tame",
            "_angry",
            "_collar",
            "_fur",
            "_invulnerable",
            "_shooting"
    );

    private RandomEntityVariants() {
    }

    /**
     * Enumerates consecutive numbered variants {@code <stem>_2.png},
     * {@code <stem>_3.png}, ... starting after {@code basePath} (skin 1),
     * stopping at the first missing number (gaps terminate enumeration).
     */
    public static List<String> enumerate(String basePath, Predicate<String> exists) {
        return enumerate(basePath, basePath, exists);
    }

    /**
     * Enumerates variants for {@code baseTexturePath} using
     * {@code variantBasePath} as the pack-space stem (for example,
     * {@code assets/minecraft/textures/entity/zombie/zombie.png} backed by
     * {@code assets/minecraft/mcpatcher/mob/zombie/zombie.png}).
     *
     * <p>Slot 0 (1-based skin 1) is {@code variantBasePath} if it exists in
     * the pack, otherwise {@code baseTexturePath}. Subsequent slots are
     * {@code <variantStem>_2.png}, {@code <variantStem>_3.png}, ... until
     * the first gap.</p>
     */
    public static List<String> enumerate(
            String baseTexturePath, String variantBasePath, Predicate<String> exists) {
        if (baseTexturePath == null) {
            return List.of();
        }
        if (variantBasePath == null || exists == null || !endsWithPng(variantBasePath)) {
            return List.of(baseTexturePath);
        }
        String stem = variantBasePath.substring(0, variantBasePath.length() - PNG_SUFFIX.length());
        List<String> variants = new ArrayList<>();
        String skin1 = (!variantBasePath.equals(baseTexturePath) && exists.test(variantBasePath))
                ? variantBasePath
                : baseTexturePath;
        variants.add(skin1);
        for (int i = 2; ; i++) {
            String candidate = stem + "_" + i + PNG_SUFFIX;
            if (!exists.test(candidate)) {
                break;
            }
            variants.add(candidate);
        }
        return List.copyOf(variants);
    }

    /**
     * Returns the parent {@code .properties} fallback path by stripping one
     * known auxiliary suffix ({@code _eyes}, {@code _overlay}, {@code _tame},
     * {@code _angry}, {@code _collar}, {@code _fur}, {@code _invulnerable},
     * {@code _shooting}) from the filename stem, or {@code null} if no
     * suffix matches.
     */
    public static String fallbackPropertiesPath(String propertiesPath) {
        if (propertiesPath == null || !propertiesPath.endsWith(PROPERTIES_SUFFIX)) {
            return null;
        }
        int slash = propertiesPath.lastIndexOf('/');
        String dir = slash >= 0 ? propertiesPath.substring(0, slash + 1) : "";
        String stem = propertiesPath.substring(
                slash + 1, propertiesPath.length() - PROPERTIES_SUFFIX.length());
        String lowerStem = stem.toLowerCase(Locale.ROOT);
        for (String suffix : FALLBACK_SUFFIXES) {
            if (lowerStem.endsWith(suffix) && stem.length() > suffix.length()) {
                return dir + stem.substring(0, stem.length() - suffix.length()) + PROPERTIES_SUFFIX;
            }
        }
        return null;
    }

    /**
     * Resolves {@code propertiesPath} using {@code exists}, falling back to
     * {@link #fallbackPropertiesPath(String)} when the direct path is absent.
     */
    public static String resolvePropertiesPath(String propertiesPath, Predicate<String> exists) {
        if (propertiesPath == null || exists == null) {
            return null;
        }
        if (exists.test(propertiesPath)) {
            return propertiesPath;
        }
        String fallback = fallbackPropertiesPath(propertiesPath);
        if (fallback != null && exists.test(fallback)) {
            return fallback;
        }
        return null;
    }

    static boolean endsWithPng(String path) {
        return path != null && path.length() > PNG_SUFFIX.length()
                && path.regionMatches(true, path.length() - PNG_SUFFIX.length(), PNG_SUFFIX, 0, PNG_SUFFIX.length());
    }
}
