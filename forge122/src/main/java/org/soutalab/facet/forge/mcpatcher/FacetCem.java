package org.soutalab.facet.forge.mcpatcher;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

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
 * <p>Render consumption: {@link CemAdapterRegistry} maps model names to vanilla model part
 * tables and {@code RenderLivingBaseCemMixin} / {@link CemRenderRuntime} evaluate the loaded
 * programs per entity at render time. Reloads invalidate the render-side caches via
 * {@link CemRenderRuntime#invalidateAll()}.</p>
 */
public final class FacetCem {

    private static final Logger LOGGER = LogManager.getLogger("FacetCEM");

    private static volatile Map<String, CemProgram> programs = Map.of();
    private static volatile List<CemPackScanner.SkippedModel> skipped = List.of();
    /** (path, reason) pairs of rejected .jem files already named in a warning. */
    private static final Set<String> SKIPPED_WARNED = ConcurrentHashMap.newKeySet();
    /** Inert/unsupported program summaries already named in a warning (#2745). */
    private static final Set<String> INERT_WARNED = ConcurrentHashMap.newKeySet();

    private FacetCem() {}

    /** Clears all loaded CEM programs (called at the start of each resource reload). */
    public static void clear() {
        programs = Map.of();
        skipped = List.of();
        CemRenderRuntime.invalidateAll();
    }

    /**
     * Scans {@code source} for {@code optifine/cem/<modelName>.jem} models and installs all
     * valid {@link CemProgram} instances atomically. Invalid {@code .jem} files are rejected
     * whole; each rejection is named once in a warning and the full list is also logged at
     * debug level.
     */
    public static void reload(PackResourceSource source) {
        if (source == null) {
            clear();
            return;
        }
        CemPackScanner.Result result = CemPackScanner.scan(source);
        CemRenderRuntime.invalidateAll();
        programs = Collections.unmodifiableMap(new LinkedHashMap<>(result.programs()));
        skipped = List.copyOf(result.skipped());
        List<String> inert = new ArrayList<>();
        for (Map.Entry<String, CemProgram> e : programs.entrySet()) {
            CemAdapterRegistry.Adapter adapter = CemAdapterRegistry.adapterForModel(e.getKey());
            List<String> reasons = e.getValue().inertReasons(adapter == null ? null : adapter.partFields().keySet());
            if (!reasons.isEmpty()) {
                inert.add(e.getKey() + " (" + String.join("; ", reasons) + ")");
            }
        }
        if (!programs.isEmpty()) {
            if (inert.isEmpty()) {
                LOGGER.info("Loaded {} G5 CEM program(s)", programs.size());
            } else {
                LOGGER.info("Loaded {} G5 CEM program(s) ({} inert or partly unsupported)",
                        programs.size(), inert.size());
                List<String> fresh = inertWarnOnce(inert);
                if (!fresh.isEmpty()) {
                    LOGGER.warn("CEM program(s) that cannot fully apply, still installed: {}",
                            String.join(", ", fresh));
                }
            }
        }
        if (!skipped.isEmpty()) {
            List<String> fresh = skippedWarnOnce(skipped);
            if (!fresh.isEmpty()) {
                LOGGER.warn("Rejected invalid CEM .jem file(s), the rest of the pack still loads: {}",
                        String.join(", ", fresh));
            }
            LOGGER.debug("Rejected {} invalid CEM .jem file(s): {}", skipped.size(), skipped);
        }
    }

    /**
     * Names the rejections not warned about yet and marks them warned, so one malformed
     * .jem is reported once per JVM even though every resource reload rescans the same
     * broken pack. Returns the {@code "path (reason)"} strings for first-time entries.
     */
    static List<String> skippedWarnOnce(List<CemPackScanner.SkippedModel> skipped) {
        List<String> fresh = new ArrayList<>();
        for (CemPackScanner.SkippedModel s : skipped) {
            if (SKIPPED_WARNED.add(s.path() + '\n' + s.reason())) {
                fresh.add(s.path() + " (" + s.reason() + ")");
            }
        }
        return fresh;
    }

    /**
     * Names the inert/unsupported summaries not warned about yet and marks them
     * warned, so a part scale the renderer never applies (#2745) is named once
     * per JVM instead of on every resource reload. A changed summary warns again.
     */
    static List<String> inertWarnOnce(List<String> inert) {
        List<String> fresh = new ArrayList<>();
        for (String summary : inert) {
            if (INERT_WARNED.add(summary)) {
                fresh.add(summary);
            }
        }
        return fresh;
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
