package org.soutalab.facet.glcompat;

/** Resolves command diagnostics from bindings already tracked by Facet. */
final class GpuCommandDiagnostics {
    static final int UNKNOWN = -1;

    private GpuCommandDiagnostics() {}

    /** Permits cached metadata only while tracking the same live context. */
    static boolean isCacheTrusted(boolean cachingEnabled, boolean bypassCache,
                                  Object currentContext, Object cachedContext) {
        if (!cachingEnabled || bypassCache) {
            return false;
        }
        return currentContext != null && currentContext == cachedContext;
    }

    /** Substitutes the recording sentinel for a binding whose owner is uncertain. */
    static int trustedValue(boolean cacheTrusted, int cachedValue) {
        return cacheTrusted ? cachedValue : UNKNOWN;
    }
}
