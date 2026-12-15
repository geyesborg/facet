package org.soutalab.facet.vulkan;

import org.soutalab.facet.harness.HarnessConfig;

/**
 * One gate for the repeating diagnostic lines the renderer writes to stdout.
 * <p>
 * Measured on the operator's own session (2026-10-11): the
 * renderer printed {@code FACET_MODEL_MATRIX} for every model list of every frame, and the game's log passed
 * <b>100,000 lines</b> - Prism stopped displaying it and warned that the game was still writing to the file and wasting
 * storage. A repeating line on the render thread is also a synchronous write per line, which is a real cost in the
 * frame the user is playing.
 * <p>
 * So the repeating instruments are off unless something is actually measuring: a validation run
 * ({@code -Dfacet.validation=true} is what the fixture sets, {@code -Dfacet.vulkan.validation=true} is the Khronos
 * layer), or an explicit {@code -Dfacet.vulkan.diagnostics=true}. One-shot lines that identify the configuration
 * (the GL-less markers, the device, the window renderer, the backend description) are deliberately NOT behind this
 * gate: they are what a support log needs, and they are written once.
 */
public final class VulkanDiagnostics {
    /** Explicit switch, for a support session that wants the repeating lines without a validation run. */
    public static final String PROPERTY = "facet.vulkan.diagnostics";

    /**
     * The switch, the Vulkan validation layer, and nothing else - with the switch's explicit value
     * winning over the layer term.
     * <p>
     * {@code facet.validation} used to count as a trigger, and it is the acceptance fixture's own switch - the leg
     * runner always passes it - so every KPI leg ran with the renderer's repeating censuses on: the target census
     * alone is documented at ~0.5-1.0 ms a frame for this scene. A fixture switch is not a reason to spend that in the
     * frame being measured. A run that wants the lines asks for them with {@code facet.vulkan.diagnostics}, which the
     * leg runner can pass when a leg's purpose is the census rather than the frame time.
     * <p>
     * The layer term reintroduced the same spend through the back door: the harness defaults
     * {@code vulkanValidation} on, so a KPI leg that kept the Khronos layer for correctness also kept every
     * census - and an explicit {@code -Dfacet.vulkan.diagnostics=false} was silently ignored, because the
     * resolution was a plain OR. Measured on the title screen (RTX 4080, 3840x2160, issue #1561): the
     * diagnostics-plus-batch-timings spend is a large share of the remaining gap to the 240 Hz line, so a
     * frame-time leg needs a way to decline the instruments without declining the validation layer.
     * An explicit property value is that decline (or request); only a run that names no value falls
     * back to the layer term, so census legs keep their current default.
     */
    private static final boolean ENABLED = facet$resolveEnabled(
            System.getProperty(PROPERTY), HarnessConfig.bool("vulkanValidation", true));

    /** The launch-time resolution: an explicit property value wins; absent, the validation term decides. */
    static boolean facet$resolveEnabled(String explicit, boolean validationRequested) {
        return explicit != null ? Boolean.parseBoolean(explicit.trim()) : validationRequested;
    }

    /**
     * The video settings screen's override, or null when unset: the launch-time
     * resolution above stays the seat for legs and harness runs, and the setting wins
     * while it is pushed (a support session can turn the repeating lines on - or a
     * measurement session off - without relaunching).
     */
    private static volatile Boolean enabledOverride;

    private VulkanDiagnostics() {
    }

    public static void setEnabledOverride(Boolean enabled) {
        enabledOverride = enabled;
    }

    /** {@return whether the repeating diagnostic lines should be written this run}. */
    public static boolean enabled() {
        // Wave 18: when no override differs from ENABLED (the steady-state path), both branches
        // return ENABLED without touching System.getProperty or HarnessConfig.enabled().
        Boolean override = enabledOverride;
        if (override == null || override.booleanValue() == ENABLED) {
            return ENABLED;
        }
        // The launch seats keep the last word while either is in play: a harness run
        // (whose validation state feeds ENABLED) or a launch line that named the
        // property must not be cancelled by the settings bridge pushing the config's
        // default at startup.
        if (System.getProperty(PROPERTY) != null || HarnessConfig.enabled()) {
            return ENABLED;
        }
        return override.booleanValue();
    }

    /**
     * {@return whether a bounded diagnostic line may still be written}.
     * <p>
     * The bound is the second half of the fix: a validation run is allowed to print, but not without limit. Callers
     * keep their own counter and pass it in, so the line that stops is the caller's own named one.
     */
    public static boolean withinLimit(int written, int limit) {
        return enabled() && written < limit;
    }
}
