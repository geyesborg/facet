package org.soutalab.facet.forge.mcpatcher;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.soutalab.facet.core.cem.CemPackScanner;
import org.soutalab.facet.core.cem.CemProgram;
import org.soutalab.facet.core.mcpatcher.PackResourceSource;

/**
 * Live CEM runtime state on the Forge 1.12.2 side: reloads validated G5 {@link CemProgram}
 * definitions from {@code assets/minecraft/optifine/cem/<modelName>.jem} across active resource
 * packs on every resource/atlas reload (wired from {@code CtmAtlas.register}).
 *
 * <p>Scope note: entity model adapter registration and {@code RenderManager}/{@code RenderLivingBase}
 * render replacement are intentionally deferred to a dedicated follow-up because the tree does not
 * yet carry a model-adapter registry seat.</p>
 */
public final class FacetCem {

    private static final Logger LOGGER = LogManager.getLogger("FacetCEM");

    private static volatile Map<String, CemProgram> programs = Map.of();
    private static volatile List<CemPackScanner.SkippedModel> skipped = List.of();

    private FacetCem() {}

    /** Clears all loaded CEM programs (called at the start of each resource reload). */
    public static void clear() {
        programs = Map.of();
        skipped = List.of();
    }

    /**
     * Scans {@code source} for {@code optifine/cem/<modelName>.jem} models and installs all
     * valid {@link CemProgram} instances atomically. Invalid {@code .jem} files are rejected
     * whole and logged at debug level.
     */
    public static void reload(PackResourceSource source) {
        if (source == null) {
            clear();
            return;
        }
        CemPackScanner.Result result = CemPackScanner.scan(source);
        programs = Collections.unmodifiableMap(new LinkedHashMap<>(result.programs()));
        skipped = List.copyOf(result.skipped());
        if (!programs.isEmpty()) {
            LOGGER.info("Loaded {} G5 CEM program(s)", programs.size());
        }
        if (!skipped.isEmpty()) {
            LOGGER.debug("Rejected {} invalid CEM .jem file(s): {}", skipped.size(), skipped);
        }
    }

    public static boolean hasPrograms() {
        return !programs.isEmpty();
    }

    public static int programCount() {
        return programs.size();
    }

    public static CemProgram program(String modelName) {
        return modelName == null ? null : programs.get(modelName);
    }

    public static Map<String, CemProgram> programs() {
        return programs;
    }

    public static List<CemPackScanner.SkippedModel> skipped() {
        return skipped;
    }
}
