package org.soutalab.facet.vulkan;

import org.soutalab.facet.core.DebugProps;

/**
 * The switch for diagnostic lines that repeat for the whole session ("every Nth frame / group / draw").
 * <p>
 * Measured need (leg {@code tickjfr-facet-2}, AMD, world, shipping flags): the steady state wrote about 600 lines a
 * second, every one through Forge's {@code TracingPrintStream}, which walks the caller's stack per line - the
 * group-viewport line alone was 0.7% of the client thread's samples, and the log grew without bound in normal play.
 * The bounded first-N lines stay as they are; only the periodic repeats need {@code -Dfacet.debug.periodicLogs=true}.
 */
public final class PeriodicLog {
    public static final boolean ENABLED = DebugProps.bool("facet.debug.periodicLogs");
    private static final boolean PROPERTY_SET = System.getProperty("facet.debug.periodicLogs") != null;

    /**
     * The video settings screen's override, or null when unset: the property above stays
     * the launch-time seat, and the setting wins while it is pushed.
     */
    private static volatile Boolean enabledOverride;

    private PeriodicLog() {
    }

    public static void setEnabledOverride(Boolean enabled) {
        enabledOverride = enabled;
    }

    /** {@return whether the periodic diagnostic lines should be written}. */
    public static boolean enabled() {
        // A launch line that named the property keeps the last word: the settings
        // bridge pushes the config's value (default off) at startup, and that push
        // must not silently cancel a -D a leg or a support launch set on purpose.
        if (PROPERTY_SET) {
            return ENABLED;
        }
        Boolean override = enabledOverride;
        return override != null ? override.booleanValue() : ENABLED;
    }
}
