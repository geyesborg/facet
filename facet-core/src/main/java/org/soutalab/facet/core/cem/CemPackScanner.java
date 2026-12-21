package org.soutalab.facet.core.cem;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

import org.soutalab.facet.core.mcpatcher.PackResourceSource;

/**
 * Scans a {@link PackResourceSource} for G5 CEM {@code .jem} models exclusively under
 * {@code assets/minecraft/optifine/cem/<modelName>.jem} ({@code mcpatcher/cem} is ignored per G5).
 * The extension is recognised case-insensitively ({@code cow.JEM} loads; the
 * lowercase spelling wins when both ship), the model stem stays exact.
 * Any {@code .jem} that fails validation is rejected as a whole and recorded in {@link Result#skipped()}.
 */
public final class CemPackScanner {

    public static final String CEM_PREFIX = "assets/minecraft/optifine/cem/";
    public static final String JEM_SUFFIX = ".jem";

    public record SkippedModel(String path, String reason) {}

    public record Result(
            Map<String, CemProgram> programs,
            List<SkippedModel> skipped) {
        public Result {
            programs = Collections.unmodifiableMap(new LinkedHashMap<>(programs));
            skipped = List.copyOf(skipped);
        }
    }

    private CemPackScanner() {}

    public static Result scan(PackResourceSource source) {
        if (source == null) {
            return new Result(Map.of(), List.of());
        }
        TreeSet<String> sortedPaths = new TreeSet<>(source.paths());
        Map<String, CemProgram> programs = new LinkedHashMap<>();
        List<SkippedModel> skipped = new ArrayList<>();
        CemModelParser.ResourceLoader loader = source::read;

        for (String path : sortedPaths) {
            if (!path.startsWith(CEM_PREFIX) || !endsWithJem(path)) {
                continue;
            }
            if (!path.endsWith(JEM_SUFFIX)
                    && sortedPaths.contains(
                            path.substring(0, path.length() - JEM_SUFFIX.length()) + JEM_SUFFIX)) {
                // Both spellings ship: the canonical lowercase .jem wins,
                // the uppercase-extension twin is not a second model.
                continue;
            }
            String modelName = path.substring(CEM_PREFIX.length(), path.length() - JEM_SUFFIX.length());
            String variantBase = numberedVariantBase(modelName);
            if (variantBase != null) {
                // Era numbered variants (wolf2.jem, wolf3.jem, ...; the
                // unnumbered file is variant 1) are selected per entity,
                // but program lookup is base-name only, so a variant file
                // stored under its own key would silently never be
                // selected. Record it like any other skipped model until
                // a per-entity variant seat exists.
                skipped.add(new SkippedModel(path,
                        "numbered CEM variant '" + modelName + "' of '" + variantBase
                                + "' is never selected (no per-entity variant seat yet)"));
                continue;
            }
            if (modelName.isEmpty() || modelName.indexOf('/') >= 0) {
                // G5 models live directly under optifine/cem/; a subfolder
                // (or nameless) .jem is not loaded, but record it like any
                // other skipped model instead of dropping it silently.
                skipped.add(new SkippedModel(path,
                        "CEM model is not directly under " + CEM_PREFIX));
                continue;
            }
            try {
                byte[] bytes = source.read(path);
                if (bytes == null) {
                    continue;
                }
                String json = new String(bytes, StandardCharsets.UTF_8);
                CemProgram program = CemModelParser.parse(modelName, path, json, loader, null);
                programs.put(modelName, program);
            } catch (CemParseException | IOException e) {
                skipped.add(new SkippedModel(path, e.getMessage() == null ? e.toString() : e.getMessage()));
            }
        }
        return new Result(programs, skipped);
    }

    /**
     * Whether {@code path} carries the {@code .jem} extension in any case
     * (Windows-authored packs ship {@code cow.JEM}); the model stem itself
     * stays exact, so {@code Cow.jem} is still a distinct model name.
     */
    private static boolean endsWithJem(String path) {
        return path.length() >= JEM_SUFFIX.length()
                && path.regionMatches(true, path.length() - JEM_SUFFIX.length(),
                        JEM_SUFFIX, 0, JEM_SUFFIX.length());
    }

    /**
     * Base model name when {@code modelName} is an era numbered variant
     * ({@code wolf2}, {@code zombie_villager10}: a letter-ending base plus a
     * numeric suffix of 2 or more), otherwise {@code null}. Suffix 0/1 and
     * digit-only names are not variant grammar and keep their old handling.
     */
    private static String numberedVariantBase(String modelName) {
        int i = modelName.length();
        while (i > 0 && Character.isDigit(modelName.charAt(i - 1))) {
            i--;
        }
        if (i == 0 || i == modelName.length() || !Character.isLetter(modelName.charAt(i - 1))) {
            return null;
        }
        String suffix = modelName.substring(i);
        // Long suffixes are still variants; only the >= 2 test matters.
        boolean atLeastTwo = suffix.length() > 1
                ? suffix.chars().anyMatch(c -> c != '0')
                : suffix.charAt(0) >= '2';
        return atLeastTwo ? modelName.substring(0, i) : null;
    }
}
