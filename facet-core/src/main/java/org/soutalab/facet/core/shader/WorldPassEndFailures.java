/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 */
package org.soutalab.facet.core.shader;

import java.util.concurrent.atomic.AtomicLong;

/**
 * The process-wide count of swallowed shader-pack world-pass-end failures
 * (diagnosis T1-5a), held in the core module as a static registry: the counting
 * seat is forge-side (the world-pass-end mixin must never break the frame, so
 * it swallows and notes here), while the reading seat is the Vulkan backend's
 * FACET_VERIFY summary - and neither module may see the other's classes. The
 * count itself is the whole registry: noting and reading are the only
 * operations, and both are atomic.
 */
public final class WorldPassEndFailures {

    private static final AtomicLong COUNT = new AtomicLong();

    private WorldPassEndFailures() {
    }

    /** Notes one swallowed failure and returns the running count. */
    public static long note() {
        return COUNT.incrementAndGet();
    }

    /** How many world-pass-end failures have been noted in this process. */
    public static long count() {
        return COUNT.get();
    }
}
