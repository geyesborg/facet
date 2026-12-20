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
            if (!path.startsWith(CEM_PREFIX) || !path.endsWith(JEM_SUFFIX)) {
                continue;
            }
            String modelName = path.substring(CEM_PREFIX.length(), path.length() - JEM_SUFFIX.length());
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
}
