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
 * ({@code assets/<ns>/(mcpatcher|optifine)/mob/...}).
 *
 * <p>Kept independent of {@link McPatcherPackScanner} and
 * {@link McPatcherPackIndex}. Maps entity texture paths of the form
 * {@code assets/<ns>/textures/entity/<rest>.png} to their corresponding
 * {@code mcpatcher/mob/...} (preferred) or {@code optifine/mob/...}
 * variants and {@link MobRuleList}.</p>
 */
public final class MobPackScanner {

    private static final String ASSETS_PREFIX = "assets/";
    private static final String TEXTURES_ENTITY_SEGMENT = "/textures/entity/";
    private static final List<String> ROOTS = List.of("mcpatcher", "optifine");

    private MobPackScanner() {
    }

    /** Resolved pack assets (variants and optional rule list) for one entity texture. */
    public record MobAsset(
            String baseTexturePath,
            List<String> variants,
            MobRuleList rules,
            String propertiesPath) {
    }

    /** Scan outcome: indexed mob pack data plus any unreadable/malformed properties paths. */
    public record Result(Index index, List<String> skipped) {
    }

    /** Immutable index of mob variants and rule files discovered in a resource pack. */
    public static final class Index {
        public static final Index EMPTY = new Index(Set.of(), Map.of());

        private final Set<String> mobPaths;
        private final Map<String, MobRuleList> ruleLists;

        Index(Set<String> mobPaths, Map<String, MobRuleList> ruleLists) {
            this.mobPaths = Collections.unmodifiableSet(new HashSet<>(mobPaths));
            this.ruleLists = Collections.unmodifiableMap(new HashMap<>(ruleLists));
        }

        public boolean isEmpty() {
            return mobPaths.isEmpty() && ruleLists.isEmpty();
        }

        /**
         * Looks up Random Entities variants and rules for
         * {@code assets/<ns>/textures/entity/<rest>.png}. Returns {@code null}
         * when the pack defines neither variant PNGs nor a matching rule list.
         */
        public MobAsset lookup(String entityTexturePath) {
            if (isEmpty() || !RandomEntityVariants.endsWithPng(entityTexturePath)) {
                return null;
            }
            for (String root : ROOTS) {
                String mobPng = toMobPath(entityTexturePath, root);
                if (mobPng == null) {
                    return null;
                }
                List<String> variants = RandomEntityVariants.enumerate(
                        entityTexturePath, mobPng, mobPaths::contains);
                String directProps = mobPng.substring(0, mobPng.length() - 4) + ".properties";
                String resolvedProps = RandomEntityVariants.resolvePropertiesPath(
                        directProps, ruleLists::containsKey);
                MobRuleList rules = resolvedProps != null
                        ? ruleLists.get(resolvedProps)
                        : MobRuleList.EMPTY;
                boolean hasVariantOverride = variants.size() > 1
                        || (!variants.isEmpty() && !variants.get(0).equals(entityTexturePath));
                if (hasVariantOverride || !rules.isEmpty()) {
                    return new MobAsset(entityTexturePath, variants, rules, resolvedProps);
                }
            }
            return null;
        }
    }

    /**
     * Rewrites {@code assets/<ns>/textures/entity/<rest>} to
     * {@code assets/<ns>/<root>/mob/<rest>}, or returns {@code null} if
     * {@code entityTexturePath} does not match the entity texture layout.
     */
    public static String toMobPath(String entityTexturePath, String root) {
        if (entityTexturePath == null || root == null || !entityTexturePath.startsWith(ASSETS_PREFIX)) {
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
        return ASSETS_PREFIX + namespace + "/" + root + "/mob/" + rest;
    }

    /** Scans {@code source} for all mob variants and {@code .properties} under {@code mcpatcher/mob} and {@code optifine/mob}. */
    public static Result scan(PackResourceSource source) throws IOException {
        if (source == null) {
            return new Result(Index.EMPTY, List.of());
        }
        Set<String> mobPaths = new HashSet<>();
        List<String> propPaths = new ArrayList<>();
        for (String path : source.paths()) {
            if (!isMobAssetPath(path)) {
                continue;
            }
            if (RandomEntityVariants.endsWithPng(path)) {
                mobPaths.add(path);
            } else if (path.endsWith(".properties")) {
                propPaths.add(path);
            }
        }
        propPaths.sort(Comparator.naturalOrder());

        Map<String, MobRuleList> ruleLists = new HashMap<>();
        List<String> skipped = new ArrayList<>();
        for (String path : propPaths) {
            byte[] bytes = source.read(path);
            if (bytes == null) {
                skipped.add(path);
                continue;
            }
            try {
                McPatcherProperties props = McPatcherProperties.parse(new InputStreamReader(
                        new ByteArrayInputStream(bytes), StandardCharsets.UTF_8));
                ruleLists.put(path, MobRuleList.parse(props));
            } catch (IOException | RuntimeException e) {
                skipped.add(path);
            }
        }
        Index index = (mobPaths.isEmpty() && ruleLists.isEmpty())
                ? Index.EMPTY
                : new Index(mobPaths, ruleLists);
        return new Result(index, List.copyOf(skipped));
    }

    private static boolean isMobAssetPath(String path) {
        if (path == null || !path.startsWith(ASSETS_PREFIX)) {
            return false;
        }
        String[] seg = path.split("/");
        return seg.length >= 5
                && seg[0].equals("assets")
                && !seg[1].isEmpty()
                && (seg[2].equals("mcpatcher") || seg[2].equals("optifine"))
                && seg[3].equals("mob");
    }
}
