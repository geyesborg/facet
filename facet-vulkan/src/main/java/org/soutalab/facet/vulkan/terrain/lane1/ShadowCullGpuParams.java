package org.soutalab.facet.vulkan.terrain.lane1;

import org.soutalab.facet.core.frame.CameraPose;
import org.soutalab.facet.core.frame.FrustumPlanes;
import org.soutalab.facet.core.geometry.SectionDesc;
import org.soutalab.facet.core.shader.ShadowCulling;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

/**
 * Host-side packer for {@link Lane1Shaders#SHADOW_CULL_COMPUTE}'s 256-byte {@code std140}
 * uniform block and 16-byte push constant.
 *
 * <p>Absorbs every {@code shadow.culling} mode ({@code DEFAULT}, {@code DISTANCE},
 * {@code SAFE_ZONE}, {@code ADVANCED}), the {@code frustum.culling} switch, and the
 * {@code shadowDistanceRenderMul} distance gate into the GPU compute cull pass so
 * shadow-pass opaque terrain never falls back to CPU section iteration. The
 * shadow-plane test itself is packed as always active: it is the render volume's
 * trivial reject (a section outside the shadow camera's frustum writes nothing
 * into the shadow map), which the pack's culling switch and mode do not govern;
 * they govern only the layers above it (the SAFE_ZONE keep is the reject's
 * exception, the ADVANCED sweep an additional cull).
 *
 * <p>For {@code ADVANCED} mode, the light-direction sweep offset per main-frustum plane
 * ({@code max(0, shadowDistance * dot(mainPlane.xyz, lightDir))}) is independent of
 * section position, so it is folded into {@code sweptMainPlanes[i].w} once per frame in
 * double precision on the host. The compute shader then runs the exact same 6-plane
 * positive-vertex test in main-camera-relative space.
 */
final class ShadowCullGpuParams {

    static final int UBO_BYTES = 256;
    static final int PUSH_BYTES = 16;

    static final int FLAG_FRUSTUM_ACTIVE = 1;
    static final int FLAG_SAFE_ZONE = 1 << 1;
    static final int FLAG_ADVANCED_SWEEP = 1 << 2;
    static final int FLAG_DISTANCE_GATE = 1 << 3;
    static final int FLAG_FACE_BUCKETS = 1 << 4;

    record Packed(int flags, int faceKeepMask) {
        ByteBuffer writePushConstants(ByteBuffer push, int sectionCount, int regionStride) {
            return push.putInt(sectionCount).putInt(regionStride).putInt(flags).putInt(faceKeepMask).flip();
        }
    }

    record AxisRun(int firstQuad, int quadCount) {}

    private static final long OFFSET_SHADOW_PLANES = 0L;
    private static final long OFFSET_SWEPT_MAIN_PLANES = 96L;
    private static final long OFFSET_SHADOW_CAM_SECTION = 192L;
    private static final long OFFSET_SHADOW_CAM_FRAC = 208L;
    private static final long OFFSET_MAIN_CAM_SECTION = 224L;
    private static final long OFFSET_MAIN_CAM_FRAC = 240L;

    private ShadowCullGpuParams() {
    }

    /**
     * Packs the frame's shadow-cull uniform block into {@code ubo} (at least {@link #UBO_BYTES}
     * bytes) and returns the flags and SOLID face keep mask for the compute shader's push constants.
     */
    static Packed pack(MemorySegment ubo,
                       ShadowCulling culling,
                       FrustumPlanes shadowFrustum,
                       CameraPose shadowPose,
                       FrustumPlanes mainFrustum,
                       CameraPose mainPose,
                       float shadowDistance,
                       float gateDistance) {
        ShadowCulling effective = culling != null ? culling : ShadowCulling.DEFAULTS;
        // The shadow-plane test is the render volume's trivial reject, not one of
        // the pack's culling layers: a section missing the shadow camera's frustum
        // writes no fragment into the shadow map, so the test runs in every mode
        // (mirroring TerrainCullStage.shadowSectionVisible). The SAFE_ZONE keep is
        // armed whenever the mode carries it; only the ADVANCED view sweep stays
        // gated on the pack's culling being active.
        int flags = FLAG_FRUSTUM_ACTIVE | FLAG_FACE_BUCKETS;
        if (effective.mode() == ShadowCulling.Mode.SAFE_ZONE
                && mainPose != null && effective.voxelDistance() > 0.0f) {
            flags |= FLAG_SAFE_ZONE;
        } else if (effective.cullingActive()
                && effective.mode() == ShadowCulling.Mode.ADVANCED
                && mainFrustum != null && mainPose != null) {
            flags |= FLAG_ADVANCED_SWEEP;
        }
        if (gateDistance >= 0.0f) {
            flags |= FLAG_DISTANCE_GATE;
        }

        // Bytes 0..95: shadowPlanes[6]
        for (int p = 0; p < FrustumPlanes.PLANE_COUNT; p++) {
            long base = OFFSET_SHADOW_PLANES + p * 16L;
            ubo.set(ValueLayout.JAVA_FLOAT, base, shadowFrustum.coefficient(p, 0));
            ubo.set(ValueLayout.JAVA_FLOAT, base + 4L, shadowFrustum.coefficient(p, 1));
            ubo.set(ValueLayout.JAVA_FLOAT, base + 8L, shadowFrustum.coefficient(p, 2));
            ubo.set(ValueLayout.JAVA_FLOAT, base + 12L, shadowFrustum.coefficient(p, 3));
        }

        // Bytes 96..191: sweptMainPlanes[6] (used when FLAG_ADVANCED_SWEEP is set)
        if ((flags & FLAG_ADVANCED_SWEEP) != 0) {
            double yaw = Math.toRadians(shadowPose.yawDegrees());
            double pitch = Math.toRadians(shadowPose.pitchDegrees());
            double dirX = -Math.sin(yaw) * Math.cos(pitch);
            double dirY = -Math.sin(pitch);
            double dirZ = Math.cos(yaw) * Math.cos(pitch);
            double sweep = shadowDistance > 0.0f ? shadowDistance : 0.0;
            for (int p = 0; p < FrustumPlanes.PLANE_COUNT; p++) {
                float a = mainFrustum.coefficient(p, 0);
                float b = mainFrustum.coefficient(p, 1);
                float c = mainFrustum.coefficient(p, 2);
                double w = mainFrustum.coefficient(p, 3);
                double reach = a * dirX + b * dirY + c * dirZ;
                if (reach > 0.0) {
                    w += sweep * reach;
                }
                long base = OFFSET_SWEPT_MAIN_PLANES + p * 16L;
                ubo.set(ValueLayout.JAVA_FLOAT, base, a);
                ubo.set(ValueLayout.JAVA_FLOAT, base + 4L, b);
                ubo.set(ValueLayout.JAVA_FLOAT, base + 8L, c);
                ubo.set(ValueLayout.JAVA_FLOAT, base + 12L, (float) w);
            }
        } else {
            for (long off = OFFSET_SWEPT_MAIN_PLANES; off < OFFSET_SHADOW_CAM_SECTION; off += 4L) {
                ubo.set(ValueLayout.JAVA_FLOAT, off, 0.0f);
            }
        }

        // Bytes 192..223: shadowCamSection + shadowCamFrac (w = gateDistanceSq)
        CameraSection shadowOrigin = CameraSection.of(shadowPose);
        ubo.set(ValueLayout.JAVA_INT, OFFSET_SHADOW_CAM_SECTION, shadowOrigin.x());
        ubo.set(ValueLayout.JAVA_INT, OFFSET_SHADOW_CAM_SECTION + 4L, shadowOrigin.y());
        ubo.set(ValueLayout.JAVA_INT, OFFSET_SHADOW_CAM_SECTION + 8L, shadowOrigin.z());
        ubo.set(ValueLayout.JAVA_INT, OFFSET_SHADOW_CAM_SECTION + 12L, 0);

        float gateDistSq = gateDistance >= 0.0f ? gateDistance * gateDistance : 0.0f;
        ubo.set(ValueLayout.JAVA_FLOAT, OFFSET_SHADOW_CAM_FRAC, shadowOrigin.fracX());
        ubo.set(ValueLayout.JAVA_FLOAT, OFFSET_SHADOW_CAM_FRAC + 4L, shadowOrigin.fracY());
        ubo.set(ValueLayout.JAVA_FLOAT, OFFSET_SHADOW_CAM_FRAC + 8L, shadowOrigin.fracZ());
        ubo.set(ValueLayout.JAVA_FLOAT, OFFSET_SHADOW_CAM_FRAC + 12L, gateDistSq);

        // Bytes 224..255: mainCamSection + mainCamFrac (w = voxelDistanceSq)
        CameraSection mainOrigin = mainPose != null ? CameraSection.of(mainPose) : shadowOrigin;
        ubo.set(ValueLayout.JAVA_INT, OFFSET_MAIN_CAM_SECTION, mainOrigin.x());
        ubo.set(ValueLayout.JAVA_INT, OFFSET_MAIN_CAM_SECTION + 4L, mainOrigin.y());
        ubo.set(ValueLayout.JAVA_INT, OFFSET_MAIN_CAM_SECTION + 8L, mainOrigin.z());
        ubo.set(ValueLayout.JAVA_INT, OFFSET_MAIN_CAM_SECTION + 12L, 0);

        float voxelDist = effective.voxelDistance() > 0.0f ? effective.voxelDistance() : 0.0f;
        float voxelDistSq = voxelDist * voxelDist;
        ubo.set(ValueLayout.JAVA_FLOAT, OFFSET_MAIN_CAM_FRAC, mainOrigin.fracX());
        ubo.set(ValueLayout.JAVA_FLOAT, OFFSET_MAIN_CAM_FRAC + 4L, mainOrigin.fracY());
        ubo.set(ValueLayout.JAVA_FLOAT, OFFSET_MAIN_CAM_FRAC + 8L, mainOrigin.fracZ());
        ubo.set(ValueLayout.JAVA_FLOAT, OFFSET_MAIN_CAM_FRAC + 12L, voxelDistSq);

        return new Packed(flags, faceKeepMask(shadowPose));
    }

    /** Keeps faces whose outward normal opposes the shadow pose's forward direction. */
    static int faceKeepMask(CameraPose shadowPose) {
        double yaw = Math.IEEEremainder(shadowPose.yawDegrees(), 360.0);
        double pitch = Math.IEEEremainder(shadowPose.pitchDegrees(), 360.0);
        // Preserve exact zeros at cardinal angles, where these faces have zero projected area.
        double cosPitch = Math.abs(pitch) == 90.0 ? 0.0 : Math.cos(Math.toRadians(pitch));
        double dirX = Math.abs(yaw) == 180.0 ? 0.0 : -Math.sin(Math.toRadians(yaw)) * cosPitch;
        double dirY = Math.abs(pitch) == 180.0 ? 0.0 : -Math.sin(Math.toRadians(pitch));
        double dirZ = Math.abs(yaw) == 90.0 ? 0.0 : Math.cos(Math.toRadians(yaw)) * cosPitch;
        return (dirX < 0.0 ? 1 : 0) | (dirX > 0.0 ? 2 : 0)
                | (dirY < 0.0 ? 4 : 0) | (dirY > 0.0 ? 8 : 0)
                | (dirZ < 0.0 ? 16 : 0) | (dirZ > 0.0 ? 32 : 0);
    }

    /** Mirrors the compute shader's SOLID axis emission, in slab order. */
    static List<AxisRun> evaluateFaceRuns(int keepMask, int[] faceCounts, int axisBase) {
        List<AxisRun> runs = new ArrayList<>(3);
        int cursor = axisBase;
        int runStart = axisBase;
        int runQuads = 0;
        for (int face = 0; face < 6; face++) {
            int quads = faceCounts[face];
            if (quads == 0) {
                continue;
            }
            if ((keepMask & (1 << face)) != 0) {
                if (runQuads == 0) {
                    runStart = cursor;
                }
                runQuads += quads;
            } else if (runQuads > 0) {
                runs.add(new AxisRun(runStart, runQuads));
                runQuads = 0;
            }
            cursor += quads;
        }
        if (runQuads > 0) {
            runs.add(new AxisRun(runStart, runQuads));
        }
        return runs;
    }

    /**
     * Pure-Java float32 mirror of {@link Lane1Shaders#SHADOW_CULL_COMPUTE}'s visibility test
     * reading the packed {@code std140} UBO segment directly, for equivalence verification.
     */
    static boolean evaluatePacked(MemorySegment ubo, int flags, SectionDesc desc) {
        int sCamX = ubo.get(ValueLayout.JAVA_INT, OFFSET_SHADOW_CAM_SECTION);
        int sCamY = ubo.get(ValueLayout.JAVA_INT, OFFSET_SHADOW_CAM_SECTION + 4L);
        int sCamZ = ubo.get(ValueLayout.JAVA_INT, OFFSET_SHADOW_CAM_SECTION + 8L);
        float sFracX = ubo.get(ValueLayout.JAVA_FLOAT, OFFSET_SHADOW_CAM_FRAC);
        float sFracY = ubo.get(ValueLayout.JAVA_FLOAT, OFFSET_SHADOW_CAM_FRAC + 4L);
        float sFracZ = ubo.get(ValueLayout.JAVA_FLOAT, OFFSET_SHADOW_CAM_FRAC + 8L);

        float mnX = (desc.sectionX() - sCamX) * 16.0f - sFracX;
        float mnY = (desc.sectionY() - sCamY) * 16.0f - sFracY;
        float mnZ = (desc.sectionZ() - sCamZ) * 16.0f - sFracZ;
        float mxX = mnX + 16.0f;
        float mxY = mnY + 16.0f;
        float mxZ = mnZ + 16.0f;

        if ((flags & FLAG_FRUSTUM_ACTIVE) != 0) {
            if (!planesVisible(ubo, OFFSET_SHADOW_PLANES, mnX, mnY, mnZ, mxX, mxY, mxZ)) {
                if ((flags & FLAG_SAFE_ZONE) == 0) {
                    return false;
                }
                int mCamX = ubo.get(ValueLayout.JAVA_INT, OFFSET_MAIN_CAM_SECTION);
                int mCamY = ubo.get(ValueLayout.JAVA_INT, OFFSET_MAIN_CAM_SECTION + 4L);
                int mCamZ = ubo.get(ValueLayout.JAVA_INT, OFFSET_MAIN_CAM_SECTION + 8L);
                float mFracX = ubo.get(ValueLayout.JAVA_FLOAT, OFFSET_MAIN_CAM_FRAC);
                float mFracY = ubo.get(ValueLayout.JAVA_FLOAT, OFFSET_MAIN_CAM_FRAC + 4L);
                float mFracZ = ubo.get(ValueLayout.JAVA_FLOAT, OFFSET_MAIN_CAM_FRAC + 8L);
                float voxelDistSq = ubo.get(ValueLayout.JAVA_FLOAT, OFFSET_MAIN_CAM_FRAC + 12L);

                float mMinX = (desc.sectionX() - mCamX) * 16.0f - mFracX;
                float mMinY = (desc.sectionY() - mCamY) * 16.0f - mFracY;
                float mMinZ = (desc.sectionZ() - mCamZ) * 16.0f - mFracZ;
                float dvX = Math.max(0.0f, Math.max(mMinX, -(mMinX + 16.0f)));
                float dvY = Math.max(0.0f, Math.max(mMinY, -(mMinY + 16.0f)));
                float dvZ = Math.max(0.0f, Math.max(mMinZ, -(mMinZ + 16.0f)));
                if (dvX * dvX + dvY * dvY + dvZ * dvZ > voxelDistSq) {
                    return false;
                }
            } else if ((flags & FLAG_ADVANCED_SWEEP) != 0) {
                int mCamX = ubo.get(ValueLayout.JAVA_INT, OFFSET_MAIN_CAM_SECTION);
                int mCamY = ubo.get(ValueLayout.JAVA_INT, OFFSET_MAIN_CAM_SECTION + 4L);
                int mCamZ = ubo.get(ValueLayout.JAVA_INT, OFFSET_MAIN_CAM_SECTION + 8L);
                float mFracX = ubo.get(ValueLayout.JAVA_FLOAT, OFFSET_MAIN_CAM_FRAC);
                float mFracY = ubo.get(ValueLayout.JAVA_FLOAT, OFFSET_MAIN_CAM_FRAC + 4L);
                float mFracZ = ubo.get(ValueLayout.JAVA_FLOAT, OFFSET_MAIN_CAM_FRAC + 8L);

                float mMinX = (desc.sectionX() - mCamX) * 16.0f - mFracX;
                float mMinY = (desc.sectionY() - mCamY) * 16.0f - mFracY;
                float mMinZ = (desc.sectionZ() - mCamZ) * 16.0f - mFracZ;
                if (!planesVisible(ubo, OFFSET_SWEPT_MAIN_PLANES,
                        mMinX, mMinY, mMinZ, mMinX + 16.0f, mMinY + 16.0f, mMinZ + 16.0f)) {
                    return false;
                }
            }
        }
        if ((flags & FLAG_DISTANCE_GATE) != 0) {
            float gateDistSq = ubo.get(ValueLayout.JAVA_FLOAT, OFFSET_SHADOW_CAM_FRAC + 12L);
            float cx = mnX + 8.0f;
            float cy = mnY + 8.0f;
            float cz = mnZ + 8.0f;
            if (cx * cx + cy * cy + cz * cz > gateDistSq) {
                return false;
            }
        }
        return true;
    }

    private static boolean planesVisible(MemorySegment ubo, long planesOffset,
                                         float mnX, float mnY, float mnZ,
                                         float mxX, float mxY, float mxZ) {
        for (int p = 0; p < FrustumPlanes.PLANE_COUNT; p++) {
            long base = planesOffset + p * 16L;
            float a = ubo.get(ValueLayout.JAVA_FLOAT, base);
            float b = ubo.get(ValueLayout.JAVA_FLOAT, base + 4L);
            float c = ubo.get(ValueLayout.JAVA_FLOAT, base + 8L);
            float w = ubo.get(ValueLayout.JAVA_FLOAT, base + 12L);
            float px = a >= 0.0f ? mxX : mnX;
            float py = b >= 0.0f ? mxY : mnY;
            float pz = c >= 0.0f ? mxZ : mnZ;
            if (a * px + b * py + c * pz + w < 0.0f) {
                return false;
            }
        }
        return true;
    }
}
