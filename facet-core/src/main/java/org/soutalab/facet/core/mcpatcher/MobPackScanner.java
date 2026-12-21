package org.soutalab.facet.core.mcpatcher;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Pack scanner for MCPatcher / OptiFine Random Entities
 * ({@code assets/<ns>/optifine/random/entity/...},
 * {@code assets/<ns>/optifine/mob/...} and
 * {@code assets/<ns>/mcpatcher/mob/...}).
 *
 * <p>Kept independent of {@link McPatcherPackScanner} and
 * {@link McPatcherPackIndex}. Maps entity texture paths of the form
 * {@code assets/<ns>/textures/entity/<rest>.png} to their variants and
 * {@link MobRuleList} under, in precedence order,
 * {@code optifine/random/entity/<rest>} (the current OptiFine root,
 * parallel to {@code textures/}), {@code optifine/mob/<rest>} and
 * {@code mcpatcher/mob/<rest>}.</p>
 */
public final class MobPackScanner {

    private static final String ASSETS_PREFIX = "assets/";
    private static final String TEXTURES_ENTITY_SEGMENT = "/textures/entity/";
    /** Variant root prefixes under {@code assets/<ns>/}, highest precedence first. */
    private static final List<String> ROOT_PREFIXES = List.of(
            "optifine/random/entity", "optifine/mob", "mcpatcher/mob");

    private MobPackScanner() {
    }

    /** Resolved pack assets (variants and optional rule list) for one entity texture. */
    public record MobAsset(
            String baseTexturePath,
            List<String> variants,
            MobRuleList rules,
            String propertiesPath) {
    }

    /** A fail-closed Random Entities entry (path of its rule file plus the reason), for WARN logging. */
    public record WarningEntry(String path, String warning) {
    }

    /** Scan outcome: indexed mob pack data, any unreadable/malformed properties paths, and fail-closed entry warnings. */
    public record Result(Index index, List<String> skipped, List<WarningEntry> warnings) {
    }

    /** Immutable index of mob variants and rule files discovered in a resource pack. */
    public static final class Index {
        public static final Index EMPTY = new Index(Set.of(), Map.of());

        private final Set<String> mobPaths;
        private final Map<String, MobRuleList> ruleLists;
        /** Canonical lowercase-extension path to the pack's actual spelling. */
        private final Map<String, String> rulePathByCanonical;

        Index(Set<String> mobPaths, Map<String, MobRuleList> ruleLists) {
            this.mobPaths = Collections.unmodifiableSet(new HashSet<>(mobPaths));
            this.ruleLists = Collections.unmodifiableMap(new HashMap<>(ruleLists));
            Map<String, String> byCanonical = new HashMap<>();
            for (String path : ruleLists.keySet()) {
                byCanonical.put(RandomEntityVariants.canonicalPropertiesPath(path), path);
            }
            this.rulePathByCanonical = Collections.unmodifiableMap(byCanonical);
        }

        public boolean isEmpty() {
            return mobPaths.isEmpty() && ruleLists.isEmpty();
        }

        /**
         * Looks up Random Entities variants and rules for
         * {@code assets/<ns>/textures/entity/<rest>.png}. Returns {@code null}
         * when the pack defines neither variant PNGs nor a matching rule list.
         *
         * <p>Variants and rules resolve independently, each from the highest
         * root that provides it: a pack split across roots (rules under
         * {@code optifine/random/entity}, numbered PNGs under
         * {@code mcpatcher/mob}, or the reverse) keeps both halves instead of
         * silently losing the lower root's. Variant lists are not merged
         * across roots, and whole-root precedence is unchanged when one root
         * provides both.</p>
         */
        public MobAsset lookup(String entityTexturePath) {
            if (isEmpty() || !RandomEntityVariants.endsWithPng(entityTexturePath)) {
                return null;
            }
            List<String> variants = null;
            String variantRootProps = null;
            MobRuleList rules = null;
            String rulesProps = null;
            for (String rootPrefix : ROOT_PREFIXES) {
                String variantPng = toVariantPath(entityTexturePath, rootPrefix);
                if (variantPng == null) {
                    return null;
                }
                boolean variantsFoundHere = false;
                if (variants == null) {
                    List<String> enumerated = RandomEntityVariants.enumerate(
                            entityTexturePath, variantPng, mobPaths::contains);
                    boolean hasVariantOverride = enumerated.size() > 1
                            || (!enumerated.isEmpty() && !enumerated.get(0).equals(entityTexturePath));
                    if (hasVariantOverride) {
                        variants = enumerated;
                        variantsFoundHere = true;
                    }
                }
                if (rules == null) {
                    String directProps = variantPng.substring(0, variantPng.length() - 4) + ".properties";
                    // Rule files are indexed under their actual spelling, which
                    // may carry an uppercase or mixed-case extension; resolve
                    // through the canonical path so any spelling is found and
                    // the asset reports the path the pack actually ships.
                    String resolvedCanonical = RandomEntityVariants.resolvePropertiesPath(
                            directProps, rulePathByCanonical::containsKey);
                    String resolvedProps = resolvedCanonical != null
                            ? rulePathByCanonical.get(
                                    RandomEntityVariants.canonicalPropertiesPath(resolvedCanonical))
                            : null;
                    MobRuleList rootRules = resolvedProps != null
                            ? ruleLists.get(resolvedProps)
                            : MobRuleList.EMPTY;
                    if (!rootRules.isEmpty()) {
                        rules = rootRules;
                        rulesProps = resolvedProps;
                    } else if (variantsFoundHere) {
                        // Keep the variant root's (empty) properties path when
                        // no root provides rules, as whole-root lookup did.
                        variantRootProps = resolvedProps;
                    }
                }
                if (variants != null && rules != null) {
                    break;
                }
            }
            if (variants == null && rules == null) {
                return null;
            }
            return new MobAsset(
                    entityTexturePath,
                    variants != null ? variants : List.of(entityTexturePath),
                    rules != null ? rules : MobRuleList.EMPTY,
                    rulesProps != null ? rulesProps : variantRootProps);
        }
    }

    /**
     * Rewrites {@code assets/<ns>/textures/entity/<rest>} to
     * {@code assets/<ns>/<root>/mob/<rest>}, or returns {@code null} if
     * {@code entityTexturePath} does not match the entity texture layout.
     */
    public static String toMobPath(String entityTexturePath, String root) {
        return root == null ? null : toVariantPath(entityTexturePath, root + "/mob");
    }

    /**
     * Rewrites {@code assets/<ns>/textures/entity/<rest>} to
     * {@code assets/<ns>/<rootPrefix>/<rest>}, or returns {@code null} if
     * {@code entityTexturePath} does not match the entity texture layout.
     */
    private static String toVariantPath(String entityTexturePath, String rootPrefix) {
        if (entityTexturePath == null || rootPrefix == null || !entityTexturePath.startsWith(ASSETS_PREFIX)) {
            return null;
        }
        int segIdx = entityTexturePath.indexOf(TEXTURES_ENTITY_SEGMENT, ASSETS_PREFIX.length());
        if (segIdx <= ASSETS_PREFIX.length()) {
            return null;
        }
        String namespace = entityTexturePath.substring(ASSETS_PREFIX.length(), segIdx);
        if (namespace.indexOf('/') >= 0) {
            return null;
        }
        String rest = entityTexturePath.substring(segIdx + TEXTURES_ENTITY_SEGMENT.length());
        if (rest.isEmpty()) {
            return null;
        }
        return ASSETS_PREFIX + namespace + "/" + rootPrefix + "/" + rest;
    }

    /** Scans {@code source} for all mob variants and {@code .properties} under {@code optifine/random/entity}, {@code optifine/mob} and {@code mcpatcher/mob}. */
    public static Result scan(PackResourceSource source) throws IOException {
        if (source == null) {
            return new Result(Index.EMPTY, List.of(), List.of());
        }
        Set<String> mobPaths = new HashSet<>();
        List<String> propPaths = new ArrayList<>();
        for (String path : source.paths()) {
            if (!isMobAssetPath(path)) {
                continue;
            }
            if (RandomEntityVariants.endsWithPng(path)) {
                mobPaths.add(path);
            } else if (RandomEntityVariants.endsWithProperties(path)) {
                propPaths.add(path);
            }
        }
        propPaths.sort(Comparator.naturalOrder());
        // One rule file per stem: when a pack ships both spellings of the
        // extension, the canonical lowercase one wins and the twin is not
        // parsed as a second rule file.
        Map<String, String> chosenByCanonical = new HashMap<>();
        for (String path : propPaths) {
            String canonical = RandomEntityVariants.canonicalPropertiesPath(path);
            String chosen = chosenByCanonical.get(canonical);
            if (chosen == null || (path.equals(canonical) && !chosen.equals(canonical))) {
                chosenByCanonical.put(canonical, path);
            }
        }
        propPaths.removeIf(path -> !path.equals(
                chosenByCanonical.get(RandomEntityVariants.canonicalPropertiesPath(path))));

        Map<String, MobRuleList> ruleLists = new HashMap<>();
        List<String> skipped = new ArrayList<>();
        List<WarningEntry> warnings = new ArrayList<>();
        for (String path : propPaths) {
            try {
                byte[] bytes = source.read(path);
                if (bytes == null) {
                    skipped.add(path);
                    continue;
                }
                McPatcherProperties props = McPatcherProperties.parse(new InputStreamReader(
                        new ByteArrayInputStream(bytes), StandardCharsets.UTF_8));
                MobRuleList rules = MobRuleList.parse(props);
                ruleLists.put(path, rules);
                for (String diagnostic : rules.diagnostics()) {
                    warnings.add(new WarningEntry(path, diagnostic));
                }
            } catch (IOException | RuntimeException e) {
                skipped.add(path);
            }
        }
        Index index = (mobPaths.isEmpty() && ruleLists.isEmpty())
                ? Index.EMPTY
                : new Index(mobPaths, ruleLists);
        return new Result(index, List.copyOf(skipped), List.copyOf(warnings));
    }

    private static boolean isMobAssetPath(String path) {
        if (path == null || !path.startsWith(ASSETS_PREFIX)) {
            return false;
        }
        String[] seg = path.split("/");
        if (seg.length < 5 || !seg[0].equals("assets") || seg[1].isEmpty()) {
            return false;
        }
        boolean mobRoot = (seg[2].equals("mcpatcher") || seg[2].equals("optifine"))
                && seg[3].equals("mob");
        boolean randomRoot = seg[2].equals("optifine") && seg[3].equals("random")
                && seg.length >= 6 && seg[4].equals("entity");
        return mobRoot || randomRoot;
    }
}
