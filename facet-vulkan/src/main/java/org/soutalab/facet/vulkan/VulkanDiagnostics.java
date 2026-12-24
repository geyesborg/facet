package org.soutalab.facet.vulkan;

/**
 * One gate for the repeating diagnostic lines the renderer writes to stdout.
 * <p>
 * Measured on the operator's own session (2026-10-11): the
 * renderer printed {@code FACET_MODEL_MATRIX} for every model list of every frame, and the game's log passed
 * <b>100,000 lines</b> - Prism stopped displaying it and warned that the game was still writing to the file and wasting
 * storage. A repeating line on the render thread is also a synchronous write per line, which is a real cost in the
 * frame the user is playing.
 * <p>
 * So the repeating instruments are off unless explicitly requested with
 * {@code -Dfacet.vulkan.diagnostics=true} (or the video-settings diagnostics switch). A validation
 * run is not a request: measured 2026-12-19, a validation session's log filled with the per-500-batch
 * censuses ({@code FACET_RECORD} / {@code FACET_ACCEPTED} / {@code FACET_ARRIVALS} / offer decisions)
 * because the validation term defaulted this gate on. One-shot lines that identify the configuration
 * (the GL-less markers, the device, the window renderer, the backend description) are deliberately NOT behind this
 * gate: they are what a support log needs, and they are written once.
 */
public final class VulkanDiagnostics {
    /** Explicit switch, for a support session that wants the repeating lines without a validation run. */
    public static final String PROPERTY = "facet.vulkan.diagnostics";

    /**
     * The explicit switch and nothing else. The validation layer used to count as a trigger
     * (absent property, the layer term decided), so every validation session - the operator's
     * own test instance included - ran with the repeating censuses on and the log filled with
     * per-500-batch lines nobody asked for (2026-12-19). Diagnostics are opt-in: a census leg
     * asks with {@code -Dfacet.vulkan.diagnostics=true}; a frame-time or correctness leg that
     * only wants the Khronos layer no longer pays the census spend or the log volume.
     */
    private static final boolean ENABLED = facet$resolveEnabled(System.getProperty(PROPERTY));

    /**
     * Whether the launch line named the property, latched once like
     * {@code PeriodicLog.PROPERTY_SET}: {@link #enabled()} is consulted on
     * census and bounded-log-line paths, so re-checking presence with a
     * synchronized {@code System.getProperty} lookup per call paid for a
     * launch-time fact. A property appearing after class init never changed
     * {@link #ENABLED} anyway; it only froze the settings override out, and
     * that decision is now taken once here.
     */
    private static final boolean PROPERTY_SET = System.getProperty(PROPERTY) != null;

    /**
     * The launch-time resolution: an explicit property value decides; absent
     * means off. Resolved through the {@code DebugProps} switch grammar -
     * {@code 1}/{@code true} on, {@code 0}/{@code false} off, surrounding
     * ASCII whitespace ignored, unset or unrecognised off.
     * {@code Boolean.parseBoolean} read {@code "1"} as off, so a leg arming
     * the repeating diagnostic lines with
     * {@code -Dfacet.vulkan.diagnostics=1} got silence with no sign the
     * instrument never woke, the silent shape {@code DebugProps} exists to
     * repair. A control or Unicode pad is not switch whitespace and stays
     * unrecognised.
     */
    static boolean facet$resolveEnabled(String explicit) {
        return org.soutalab.facet.core.DebugProps.parse(explicit, false);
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
        // A launch line that named the property keeps the last word: the settings
        // bridge pushes the config's value (default off) at startup, and that push
        // must not silently cancel a -D a leg or a support launch set on purpose.
        // With no property named, the settings switch decides; unset means off.
        if (PROPERTY_SET) {
            return ENABLED;
        }
        Boolean override = enabledOverride;
        return override != null ? override.booleanValue() : ENABLED;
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
