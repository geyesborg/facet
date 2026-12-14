package org.soutalab.facet.vulkan;

/**
 * The pack shadow snapshot cache gate, split out of {@code Lane2ImmediateRecorder} (#449):
 * the pure decision arithmetic that decides whether a captured pack shadow snapshot may be
 * restored or the shadow stage must record terrain again. No instance state lives here -
 * the captured snapshot itself stays on the recorder; this class owns only the two gate
 * constants and the six pure functions over them, so the gate is pinnable without a device.
 * {@code Lane2ImmediateRecorder} keeps same-name delegating wrappers for compatibility.
 */
final class PackShadowCacheGate {

    private PackShadowCacheGate() {
    }

    /** Angelica's snapshot age cap: a snapshot older than this is never restored (250 ms). */
    static final long PACK_SHADOW_CACHE_MAX_AGE_NANOS = 250_000_000L;

    /** Angelica's ShadowGraphGate base threshold: sun rotation, in degrees, that forces a redraw. */
    static final double PACK_SHADOW_CACHE_SUN_THRESHOLD_DEGREES = 0.03;

    /**
     * {@return the dedicated snapshot chain-pair identity for a shadow draw identity}: a bijective mix
     * (xor with a constant, then multiply by an odd constant), so distinct draw identities keep distinct
     * snapshots, and the one fixed point of the mix is folded away so a snapshot never equals its OWN
     * draw identity. It does NOT keep snapshots disjoint from other draws' real identities: the mix's
     * image is the whole long space, so some draw's snapshot can equal another target's real identity.
     * Nothing calls this yet - the cache shape below is unwired - and wiring it requires forcing the
     * snapshot identity into a range real identities cannot occupy (or namespacing it in the registry)
     * first; the fold alone is not that guarantee. {@code PackShadowSnapshotIdentityTest} pins all three
     * properties, including the alias the fold cannot prevent.
     */
    static long facet$packShadowSnapshotIdentity(long drawIdentity) {
        long snapshot = (drawIdentity ^ 0x5A17CA5E57A70001L) * 0x9E3779B97F4A7C15L;
        return snapshot == drawIdentity ? snapshot ^ 1L : snapshot;
    }

    /**
     * {@return the sun direction implied by a shadow model-view matrix}: the negated third column of
     * its rotation (the world-space direction the shadow camera looks along, which for the shadow stage
     * is the sun's travel direction), normalised. Only changes in this vector are read (the gate's angle
     * and its vertical magnitude for the elevation scale), so a consistent sign convention is all the
     * gate needs.
     */
    static float[] facet$packShadowSunDirection(org.joml.Matrix4fc modelView) {
        float x = -modelView.m20();
        float y = -modelView.m21();
        float z = -modelView.m22();
        float length = (float) Math.sqrt(x * x + y * y + z * z);
        if (!(length > 0.0f) || !Float.isFinite(length)) {
            return new float[]{0.0f, -1.0f, 0.0f};
        }
        return new float[]{x / length, y / length, z / length};
    }

    /** {@return the angle between two unit sun directions, in degrees}. */
    static double facet$packShadowSunAngleDegrees(float[] a, float[] b) {
        double dot = a[0] * b[0] + a[1] * b[1] + a[2] * b[2];
        dot = Math.max(-1.0, Math.min(1.0, dot));
        return Math.toDegrees(Math.acos(dot));
    }

    /**
     * {@return Angelica's elevation-scaled gate threshold, in degrees}: the base 0.03 degrees divided
     * by {@code max(0.5, sin^2(elevation))} of the captured sun - near the horizon the scale floor of
     * 0.5 doubles the threshold, suppressing the oversensitivity a raw angular gate has when the sun is
     * low and its azimuth swings fast (ShadowGraphGate's {@code deltaForElevation}).
     */
    static double facet$packShadowSunThresholdDegrees(float[] sunDirection) {
        double sinElevation = Math.min(1.0, Math.abs(sunDirection[1]));
        double scale = Math.max(0.5, sinElevation * sinElevation);
        return PACK_SHADOW_CACHE_SUN_THRESHOLD_DEGREES / scale;
    }

    /** {@return the shadow camera position read from a shadow model-view's translation}. */
    static float[] facet$packShadowCameraPosition(org.joml.Matrix4fc modelView) {
        return new float[]{modelView.m30(), modelView.m31(), modelView.m32()};
    }

    /**
     * {@return whether a pack shadow stage must record terrain instead of restoring the snapshot}:
     * always when no snapshot is valid or the target changed, otherwise only when the snapshot aged
     * past 250 ms, the sun rotated at least the elevation-scaled threshold since the capture, or the
     * shadow camera moved at least one block - the caster-set change Angelica's relay conditions
     * name as "a new shadow list arrived": a snapshot holds the casters of the volume it was captured
     * in, and a camera that left that volume by a block would present another volume's shadows.
     */
    static boolean facet$packShadowCacheDue(boolean valid, boolean targetChanged, long ageNanos,
                                              double sunAngleDegrees, double sunThresholdDegrees,
                                              boolean cameraMoved) {
        if (!valid || targetChanged) {
            return true;
        }
        return ageNanos > PACK_SHADOW_CACHE_MAX_AGE_NANOS || sunAngleDegrees >= sunThresholdDegrees
                || cameraMoved;
    }
}
