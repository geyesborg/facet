package org.soutalab.facet.forge.light;

import org.soutalab.facet.core.DebugProps;
import org.soutalab.facet.vulkan.FacetBackend;

import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.List;

/**
 * The Colored Lux feed (q-facet-v041-0062): republishes the coloured lights Lux
 * has already gathered for this frame into Facet's native terrain light grid.
 * <p>
 * Lux's own colour path is a GL program (lux:terrain) bound at the start of the
 * profiler's terrain section, fed by {@code lightBuffer} UBOs, and consumed by
 * the vanilla RenderChunk draw that follows. Facet's terrain never issues that
 * draw - {@code RenderGlobalMixin} overwrites the block layers into the native
 * Vulkan driver - so the gathered data had no consumer and the colour never
 * arrived (diagnosis DIAG-LUX-UBO-2026-12-04). The gathered list itself is
 * public API, though: {@code org.zeith.lux.client.ClientLightManager.lights},
 * a static {@code ArrayList} of {@code ColoredLight} with public fields
 * {@code x, y, z, r, g, b, a, radius}. This feed reads that list reflectively
 * (no compile-time dependency on Lux or HammerLib; both stay optional mods),
 * packs the nearest sources, and hands them to the backend through
 * {@code FacetBackend.facet$setColoredLightSources}, whose seat feeds the same
 * Lane 1 light grid Facet's own dynamic lights use. The GL converter is not
 * involved: this is published data consumed natively, not a translated GL
 * program, which is what keeps it clear of v0.4.0 condition 2.
 * <p>
 * The mapping follows Lux's terrain math (compute_light.glsl, the no-normal
 * variant terrain.vsh calls, ACCUM_MULTIPLIER = LIGHT_MULTIPLIER = 1.0 by
 * default with no override in the jar): a source contributes
 * {@code color * (1 - distance / radius)^2}, added to the lightmap light -
 * exactly the grid's own evaluation with intensity 1.0. The {@code a} field
 * plays no part in Lux's terrain math (it is the colour vec4's unused fourth
 * component) and is not carried. Where several sources overlap one vertex Lux
 * normalises the mixed colour by total intensity and scales by the strongest
 * single intensity, while the grid adds; single-source-dominant vertices -
 * the shape of the acceptance scene - agree.
 * <p>
 * Timing: Lux gathers at the terrain section's start, ahead of the block-layer
 * calls, and the driver publishes from the frame's first (SOLID) layer call,
 * so the list read here is this frame's. With reduced light refresh the list
 * updates per tick, which is also what the GL path would consume. Lux absent,
 * disabled in its own config, or the kill switch below: the seat is published
 * empty (or never touched before the first successful resolve) and terrain
 * shades exactly as it did before this feed existed.
 * <p>
 * {@code -Dfacet.luxColoredLights=false} turns the feed off entirely - the
 * A/B control for the acceptance leg.
 */
public final class LuxColoredLightFeed {

    /** The most sources one publish carries; the grid itself keeps the strongest 64. */
    public static final int MAX_FEED_LIGHTS = 256;

    /** Floats per packed record: x, y, z, radius, red, green, blue, intensity. */
    public static final int FLOATS_PER_LIGHT = 8;

    private static final boolean ENABLED =
            DebugProps.parse(System.getProperty("facet.luxColoredLights"), true);

    private static final int UNRESOLVED = 0;
    private static final int RESOLVED = 1;
    private static final int ABSENT = 2;

    private static int state = UNRESOLVED;
    private static Field lightsField;
    private static Field fieldX;
    private static Field fieldY;
    private static Field fieldZ;
    private static Field fieldR;
    private static Field fieldG;
    private static Field fieldB;
    private static Field fieldRadius;
    /** Lux's own master switch (ConfigCL.enableColoredLighting); null when unreadable. */
    private static Field luxEnabledField;

    // Publish scratch, reused every frame on the render thread (the only caller).
    private static Object[] snapshot = new Object[64];
    private static float[][] records = new float[64][];
    private static float[] distances = new float[64];
    private static Integer[] order = new Integer[64];
    private static final float[] packed = new float[MAX_FEED_LIGHTS * FLOATS_PER_LIGHT];

    private static long publishCalls;
    private static long publishLastCount;
    private static long publishMaxCount;
    private static boolean firstPrinted;

    private LuxColoredLightFeed() {
    }

    /** {@return whether the feed is switched on by the kill switch (Lux presence is separate)}. */
    public static boolean isEnabled() {
        return ENABLED;
    }

    /** {@return a compact summary of feed traffic for diagnostics}. */
    public static String diagnosticSummary() {
        return "luxFeedCalls=" + publishCalls + " luxFeedLast=" + publishLastCount
                + " luxFeedMax=" + publishMaxCount + " luxFeedState=" + state;
    }

    /**
     * Reads Lux's gathered list (when present and enabled) and publishes the
     * nearest sources to the backend's coloured-light seat. Called once per
     * frame by the terrain driver, ahead of the frame's first layer draw.
     * Any failure in the reflective read disables the feed for the rest of
     * the session rather than failing a frame: a compat feed must never be
     * the reason a frame dies.
     */
    public static void publish(FacetBackend backend, double cameraX, double cameraY, double cameraZ) {
        if (!ENABLED || backend == null) {
            return;
        }
        // Issue #1752, group 4: the coloured-lights mode from the lighting
        // settings. OFF publishes an empty seat (the supplier's lights leave
        // with it); TINTED rewrites the extracted records below; ADDED is the
        // historical verbatim mapping.
        org.soutalab.facet.forge.ui.FacetConfig.ColoredLightsMode mode =
                org.soutalab.facet.FacetMod.options().lighting.coloredLightsMode;
        if (mode == org.soutalab.facet.forge.ui.FacetConfig.ColoredLightsMode.OFF) {
            backend.facet$setColoredLightSources(packed, 0);
            publishLastCount = 0;
            return;
        }
        publishCalls++;
        if (state == ABSENT) {
            return;
        }
        if (state == UNRESOLVED && !resolve()) {
            return;
        }
        try {
            if (luxEnabledField != null && !luxEnabledField.getBoolean(null)) {
                backend.facet$setColoredLightSources(packed, 0);
                publishLastCount = 0;
                return;
            }
            Object raw = lightsField.get(null);
            if (!(raw instanceof List<?> list) || list.isEmpty()) {
                backend.facet$setColoredLightSources(packed, 0);
                publishLastCount = 0;
                return;
            }
            // Snapshot the references first: the list belongs to Lux and the
            // read of each element's fields happens after this copy. The
            // snapshot rides the reused scratch like the rest of the publish
            // state: a fresh toArray() allocated an Object[] every frame.
            int snapshotCount = snapshotInto(list);
            int count = extract(snapshot, snapshotCount);
            Arrays.fill(snapshot, 0, snapshotCount, null);
            if (mode == org.soutalab.facet.forge.ui.FacetConfig.ColoredLightsMode.TINTED) {
                for (int i = 0; i < count; i++) {
                    applyTinted(records[i]);
                }
            }
            int published = packNearest(count, cameraX, cameraY, cameraZ, MAX_FEED_LIGHTS, packed);
            backend.facet$setColoredLightSources(packed, published);
            publishLastCount = published;
            if (published > publishMaxCount) {
                publishMaxCount = published;
            }
            if (published > 0 && !firstPrinted) {
                firstPrinted = true;
                System.out.println("[Facet] FACET_LUX_FEED count=" + published);
            }
        } catch (RuntimeException | ReflectiveOperationException | LinkageError error) {
            state = ABSENT;
            System.out.println("[Facet] FACET_LUX_FEED disabled after read failure: "
                    + error.getClass().getSimpleName() + ": " + error.getMessage());
        }
    }

    /**
     * Copies Lux's gathered references into the reused snapshot scratch and
     * returns how many were copied. The scratch grows with the rest of the
     * publish state; the caller clears the copied range after extracting so
     * removed lights are not retained between frames.
     */
    static int snapshotInto(List<?> list) {
        ensureCapacity(list.size());
        Object[] copied = list.toArray(snapshot);
        if (copied != snapshot) {
            // The list grew between sizing and copying; adopt the array
            // toArray allocated as the new scratch rather than dropping it.
            snapshot = copied;
            return copied.length;
        }
        return list.size();
    }

    /** Test seat: the reused snapshot scratch, so a test can pin that no fresh array is taken. */
    static Object[] snapshotScratchForTest() {
        return snapshot;
    }

    /** Extracts up to the scratch capacity of source records from a snapshot of Lux's list. */
    private static int extract(Object[] snapshot, int snapshotCount) throws ReflectiveOperationException {
        ensureCapacity(snapshotCount);
        int count = 0;
        for (int i = 0; i < snapshotCount; i++) {
            Object element = snapshot[i];
            if (element == null) {
                continue;
            }
            float[] record = records[count];
            if (record == null) {
                record = new float[FLOATS_PER_LIGHT];
                records[count] = record;
            }
            record[0] = fieldX.getFloat(element);
            record[1] = fieldY.getFloat(element);
            record[2] = fieldZ.getFloat(element);
            record[3] = fieldRadius.getFloat(element);
            record[4] = fieldR.getFloat(element);
            record[5] = fieldG.getFloat(element);
            record[6] = fieldB.getFloat(element);
            record[7] = 1.0f;
            count++;
        }
        return count;
    }

    /**
     * Packs the {@code max} records nearest the camera out of
     * {@code records[0, count)} (8 floats each: x, y, z, radius, r, g, b,
     * intensity) into {@code out}, nearest first, and returns how many were
     * packed. Pure logic over the scratch arrays so the mapping is testable
     * without Lux present.
     */
    static int packNearest(int count, double cameraX, double cameraY, double cameraZ,
                           int max, float[] out) {
        if (count <= 0 || max <= 0) {
            return 0;
        }
        ensureCapacity(count);
        for (int i = 0; i < count; i++) {
            float[] record = records[i];
            double dx = record[0] - cameraX;
            double dy = record[1] - cameraY;
            double dz = record[2] - cameraZ;
            distances[i] = (float) (dx * dx + dy * dy + dz * dz);
            order[i] = i;
        }
        Arrays.sort(order, 0, count, (a, b) -> Float.compare(distances[a], distances[b]));
        int packedCount = Math.min(count, max);
        for (int i = 0; i < packedCount; i++) {
            System.arraycopy(records[order[i]], 0, out, i * FLOATS_PER_LIGHT, FLOATS_PER_LIGHT);
        }
        return packedCount;
    }

    /**
     * Rewrites one extracted record (8 floats: x, y, z, radius, r, g, b,
     * intensity) into the tinted encoding of issue #1752 group 4: the radius
     * becomes the source's level on the 0..15 scale and the red channel is
     * stored as the tinted marker ({@link DynamicLightPolicy#encodeTintedRed}),
     * so the terrain shader applies the torch brightness rule and takes only
     * the colour from the source. Green and blue ride verbatim; intensity is
     * kept so the grid's ranking still sees the supplier's strength.
     */
    static void applyTinted(float[] record) {
        record[3] = DynamicLightPolicy.tintedLevel(record[3]);
        record[4] = DynamicLightPolicy.encodeTintedRed(record[4]);
    }

    /** Test seat: installs records directly, bypassing the reflective extract. */
    static void seedRecordsForTest(float[][] seed) {
        ensureCapacity(seed.length);
        for (int i = 0; i < seed.length; i++) {
            records[i] = seed[i];
        }
    }

    private static void ensureCapacity(int count) {
        if (records.length >= count && snapshot.length >= count) {
            return;
        }
        int capacity = Math.max(count, records.length * 2);
        snapshot = Arrays.copyOf(snapshot, capacity);
        records = Arrays.copyOf(records, capacity);
        distances = new float[capacity];
        order = new Integer[capacity];
    }

    /** Resolves the reflective handles once. Returns false (and latches ABSENT) when Lux is not there. */
    private static boolean resolve() {
        try {
            Class<?> manager = Class.forName("org.zeith.lux.client.ClientLightManager");
            lightsField = manager.getField("lights");
            if (!List.class.isAssignableFrom(lightsField.getType())) {
                state = ABSENT;
                return false;
            }
            // The element class is named by the field's own values at runtime;
            // resolving it from the API class keeps the handle set honest even
            // if the list is empty at first resolve - the class itself is API.
            Class<?> light = Class.forName("com.zeitheron.hammercore.api.lighting.ColoredLight");
            fieldX = light.getField("x");
            fieldY = light.getField("y");
            fieldZ = light.getField("z");
            fieldR = light.getField("r");
            fieldG = light.getField("g");
            fieldB = light.getField("b");
            fieldRadius = light.getField("radius");
            try {
                Class<?> config = Class.forName("org.zeith.lux.ConfigCL");
                luxEnabledField = config.getField("enableColoredLighting");
            } catch (ReflectiveOperationException | LinkageError ignored) {
                luxEnabledField = null;
            }
            state = RESOLVED;
            return true;
        } catch (ReflectiveOperationException | LinkageError error) {
            state = ABSENT;
            System.out.println("[Facet] FACET_LUX_FEED unavailable (Colored Lux not present): "
                    + error.getClass().getSimpleName());
            return false;
        }
    }
}
