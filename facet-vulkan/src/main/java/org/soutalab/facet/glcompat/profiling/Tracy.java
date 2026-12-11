package org.soutalab.facet.glcompat.profiling;
/*
 * Converted natively into facet from Angelica's GLSM (GTNewHorizons).
 * Original: com.gtnewhorizons.angelica.glsm (Angelica, LGPL-3.0).
 * License: LGPL-3.0 (with Mesa MIT pockets where the original file notes them).
 * See THIRD_PARTY_NOTICES.md. The supplier backend SPI (RenderBackend /
 * BackendManager) was NOT carried over; execution bottoms out on facet's
 * own DirectGlVulkanSink through DirectGlExecutor.
 */


/**
 * No-op stand-in for the upstream profiler facade.
 *
 * <p>Upstream loads a native Tracy client through a service-loaded backend and records zones, plots and capture
 * requests into it. Native collection is out of scope here: this facade keeps every call site compiling and lets
 * {@code GLSMTextureLifetime} and other instrumentation sites keep their zone markers, but each method terminates
 * without touching a backend. {@link #ENABLED} stays {@code false}, so guarded call sites skip the zone bookkeeping
 * they wrap.
 *
 * <p>Restoring real collection means reintroducing upstream's profiling package together with its native backend;
 * nothing in this class should be extended to collect data on its own.
 */
public final class Tracy {

    private Tracy() {}

    /** Whether a native profiling backend is attached. Always false without native collection. */
    public static final boolean ENABLED = false;

    /** Whether fine-grained sub-zone markers are recorded. Meaningless while {@link #ENABLED} is false. */
    public static final boolean FINE_ZONES = false;

    public static final int COLOR_CLIENT = 0x3A6EA5; // blue
    public static final int COLOR_SERVER = 0xB5651D; // brown
    public static final int COLOR_WORKER = 0x3F7F3F; // green
    public static final int COLOR_SWAP = 0xAA3333; // red
    public static final int COLOR_TERRAIN = 0x2E8B8B; // teal
    public static final int COLOR_IRIS = 0x9E862E; // gold
    public static final int COLOR_FFP = 0x7A4E9E; // purple

    /**
     * A resolved zone handle. Upstream interns the name into a native source location here; without a backend the
     * handle only carries the name and color so call sites keep one allocation-free constant instead of a string.
     */
    public static final class ZoneId {
        private final String name;
        private final int color;

        private ZoneId(String name, int color) {
            this.name = name;
            this.color = color;
        }
    }

    /** Color used when a call site does not pick one. */
    private static final int DEFAULT_COLOR = COLOR_WORKER;

    /**
     * The disabled sink: every recording entry point lands here and terminates.
     * Reattaching a native backend replaces this seat, not the facade above it.
     */
    private static final class DisabledBackend {
        private DisabledBackend() {}

        private static void begin(String name, int color) {}

        private static void begin(ZoneId zone) {}

        private static void end() {}

        private static void text(String text) {}

        private static void value(long value) {}

        private static void frame() {}

        private static long plot(String name) { return 0L; }

        private static void plotValue(long plot, long value) {}
    }

    public static ZoneId zoneId(String name) {
        return zoneId(name, DEFAULT_COLOR);
    }

    public static ZoneId zoneId(String name, int color) {
        return new ZoneId(name, color);
    }

    public static void beginZone(String name) {
        beginZone(name, DEFAULT_COLOR);
    }

    public static void beginZone(String name, int color) {
        DisabledBackend.begin(name, color);
    }

    public static void beginZone(ZoneId zone) {
        DisabledBackend.begin(zone);
    }

    public static void endZone() {
        DisabledBackend.end();
    }

    public static void zoneText(String text) {
        DisabledBackend.text(text);
    }

    public static void zoneValue(long value) {
        DisabledBackend.value(value);
    }

    public static void frameMark() {
        DisabledBackend.frame();
    }

    /** No native plot exists while the profiler backend is disabled. */
    public static long plotHandle(String name) {
        return DisabledBackend.plot(name);
    }

    /** Accepts upstream instrumentation while native profiling is disabled. */
    public static void plotInt(long plot, long value) {
        DisabledBackend.plotValue(plot, value);
    }
}
