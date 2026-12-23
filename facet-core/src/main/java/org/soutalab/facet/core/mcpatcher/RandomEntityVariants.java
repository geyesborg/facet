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
     * Enumerates consecutive numbered variants starting after
     * {@code basePath} (skin 1), stopping at the first missing number
     * (gaps terminate enumeration). OptiFine spec naming
     * ({@code <stem>2.png}, {@code <stem>3.png}, ...; {@code <stem>.2.png}
     * when the stem ends in a digit) is tried first, with the legacy
     * {@code <stem>_2.png} scheme as fallback. The scheme is chosen by
     * skin 2 and never mixed within one sequence.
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
     * the pack, otherwise {@code baseTexturePath}. Subsequent slots follow
     * the OptiFine spec naming ({@code <variantStem>2.png}, ...;
     * {@code <variantStem>.2.png} when the stem ends in a digit), falling
     * back to the legacy {@code <variantStem>_2.png} scheme when no
     * spec-named skin 2 exists. The scheme is chosen by skin 2 and never
     * mixed within one sequence; enumeration stops at the first gap.
     * Each slot is probed with {@code variantBasePath}'s extension
     * spelling first and the other case ({@code .png} / {@code .PNG})
     * second, because the scanner indexes uppercase-extension sheets
     * ({@link #endsWithPng} is case-insensitive) while the variant path
     * is constructed from the lowercase vanilla texture path.</p>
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
        String preferredExtension =
                variantBasePath.substring(variantBasePath.length() - PNG_SUFFIX.length());
        String alternateExtension = PNG_SUFFIX.equals(preferredExtension) ? ".PNG" : PNG_SUFFIX;
        List<String> variants = new ArrayList<>();
        String skin1 = baseTexturePath;
        if (!variantBasePath.equals(baseTexturePath)) {
            if (exists.test(variantBasePath)) {
                skin1 = variantBasePath;
            } else if (exists.test(stem + alternateExtension)) {
                skin1 = stem + alternateExtension;
            }
        }
        variants.add(skin1);
        // ASCII digit only: Character.isDigit also accepts Unicode
        // decimal/fullwidth digits, which would probe the dotted
        // separator for a stem the spec spelling treats as letter-ending.
        char stemLast = stem.isEmpty() ? '\0' : stem.charAt(stem.length() - 1);
        String specSeparator = (stemLast >= '0' && stemLast <= '9') ? "." : "";
        String separator;
        if (slotPath(stem, specSeparator, 2, preferredExtension, alternateExtension, exists) != null) {
            separator = specSeparator;
        } else if (slotPath(stem, "_", 2, preferredExtension, alternateExtension, exists) != null) {
            separator = "_";
        } else {
            return List.copyOf(variants);
        }
        for (int i = 2; ; i++) {
            String candidate =
                    slotPath(stem, separator, i, preferredExtension, alternateExtension, exists);
            if (candidate == null) {
                break;
            }
            variants.add(candidate);
        }
        return List.copyOf(variants);
    }

    /** The existing spelling of one numbered slot, or {@code null} at a gap. */
    private static String slotPath(String stem, String separator, int index,
            String preferredExtension, String alternateExtension, Predicate<String> exists) {
        String preferred = stem + separator + index + preferredExtension;
        if (exists.test(preferred)) {
            return preferred;
        }
        String alternate = stem + separator + index + alternateExtension;
        return exists.test(alternate) ? alternate : null;
    }

    /**
     * Returns the parent {@code .properties} fallback path by stripping one
     * known auxiliary suffix ({@code _eyes}, {@code _overlay}, {@code _tame},
     * {@code _angry}, {@code _collar}, {@code _fur}, {@code _invulnerable},
     * {@code _shooting}) from the filename stem, or {@code null} if no
     * suffix matches.
     */
    public static String fallbackPropertiesPath(String propertiesPath) {
        if (!endsWithProperties(propertiesPath)) {
            return null;
        }
        int slash = propertiesPath.lastIndexOf('/');
        String dir = slash >= 0 ? propertiesPath.substring(0, slash + 1) : "";
        String stem = propertiesPath.substring(
                slash + 1, propertiesPath.length() - PROPERTIES_SUFFIX.length());
        String extension = propertiesPath.substring(
                propertiesPath.length() - PROPERTIES_SUFFIX.length());
        for (String suffix : FALLBACK_SUFFIXES) {
            if (endsWithAsciiIgnoreCase(stem, suffix) && stem.length() > suffix.length()) {
                return dir + stem.substring(0, stem.length() - suffix.length()) + extension;
            }
        }
        return null;
    }

    /**
     * Resolves {@code propertiesPath} using {@code exists}, falling back to
     * {@link #fallbackPropertiesPath(String)} when the direct path is absent.
     * Each candidate is also probed with the other extension case
     * ({@code .properties} / {@code .PROPERTIES}), because the scanner
     * indexes uppercase-extension rule files while lookup constructs the
     * lowercase path from the vanilla texture name.
     */
    public static String resolvePropertiesPath(String propertiesPath, Predicate<String> exists) {
        if (propertiesPath == null || exists == null) {
            return null;
        }
        String direct = existingSpelling(propertiesPath, exists);
        if (direct != null) {
            return direct;
        }
        String fallback = fallbackPropertiesPath(propertiesPath);
        return fallback == null ? null : existingSpelling(fallback, exists);
    }

    /** The existing spelling of one candidate, exact first, else other extension case. */
    private static String existingSpelling(String candidate, Predicate<String> exists) {
        if (exists.test(candidate)) {
            return candidate;
        }
        if (!endsWithProperties(candidate)) {
            return null;
        }
        String stem = candidate.substring(0, candidate.length() - PROPERTIES_SUFFIX.length());
        String alternate = stem + (candidate.endsWith(PROPERTIES_SUFFIX)
                ? PROPERTIES_SUFFIX.toUpperCase(Locale.ROOT) : PROPERTIES_SUFFIX);
        return exists.test(alternate) ? alternate : null;
    }

    static boolean endsWithProperties(String path) {
        return path != null && path.length() > PROPERTIES_SUFFIX.length()
                && endsWithAsciiIgnoreCase(path, PROPERTIES_SUFFIX);
    }

    /** The path with its {@code .properties} extension in canonical lowercase. */
    static String canonicalPropertiesPath(String path) {
        return endsWithProperties(path)
                ? path.substring(0, path.length() - PROPERTIES_SUFFIX.length()) + PROPERTIES_SUFFIX
                : path;
    }

    static boolean endsWithPng(String path) {
        return path != null && path.length() > PNG_SUFFIX.length()
                && endsWithAsciiIgnoreCase(path, PNG_SUFFIX);
    }

    // The extensions and fallback suffixes are fixed ASCII words
    // recognised in any ASCII case (Windows-authored packs).
    // regionMatches(ignoreCase) also folds Unicode case, so a
    // long-s or dotless-i .properties spelling landed as the known
    // extension instead of staying dead like any other mistyped
    // name. Match ASCII-only; .png and the fallback suffixes have
    // no Unicode fold and move for parity.
    private static boolean endsWithAsciiIgnoreCase(String value, String suffix) {
        int offset = value.length() - suffix.length();
        if (offset < 0) {
            return false;
        }
        for (int i = 0; i < suffix.length(); i++) {
            if (asciiLower(value.charAt(offset + i)) != asciiLower(suffix.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    private static char asciiLower(char c) {
        return c >= 'A' && c <= 'Z' ? (char) (c + ('a' - 'A')) : c;
    }
}
