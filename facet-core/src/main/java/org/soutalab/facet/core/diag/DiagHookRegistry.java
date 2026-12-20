package org.soutalab.facet.core.diag;

/**
 * The installed {@link DiagHooks} (issue #2525, maintainer ruling 2026-12-20).
 * <p>
 * The composition root installs the diag variant's implementation at
 * startup when the diag jar is present. Until then {@link #current()}
 * answers {@link DiagHooks#NONE}, which is also the correct answer in the
 * release jar, in unit tests and in any embedding without the diag
 * variant: no diagnostic area is armed and no probe code is reachable.
 * <p>
 * The no-op cost of reading {@link #current()} and an area's
 * {@code enabled()} on a hot path is measured on a perf seat before the
 * first probe moves behind a seam (ruling condition 1); a seam that costs
 * on a hot path gets redesigned rather than shipped.
 */
public final class DiagHookRegistry {

    private static volatile DiagHooks current = DiagHooks.NONE;

    private DiagHookRegistry() {
    }

    /** {@return the installed hooks, or {@link DiagHooks#NONE} when none are installed}. */
    public static DiagHooks current() {
        return current;
    }

    /** Installs the diag variant's hooks; {@code null} restores the uninstalled answer. */
    public static void install(DiagHooks hooks) {
        current = hooks == null ? DiagHooks.NONE : hooks;
    }
}
