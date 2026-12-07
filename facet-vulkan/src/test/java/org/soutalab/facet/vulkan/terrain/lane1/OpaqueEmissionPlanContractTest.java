package org.soutalab.facet.vulkan.terrain.lane1;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * q-facet-v040-0705: the opaque emission plan must stay equivalent to the
 * per-pass emit walk it replaces. The equivalence rests on four seats, and
 * each is pinned here so a later edit cannot silently drop one:
 * (1) the plan is built at cache build time (buildOpaquePlans is called from
 * the rebuild block, not from the pass path), (2) the shadow keep mask used
 * by the plan comes from the build pose - the cache key pins the pose for
 * every emit on the cache, (3) the one emit-time input outside the cache
 * key, faceBucketCulling, is recorded with the plan and a mismatch falls
 * back to the walk, and (4) the watched-section census is replayed from the
 * plan records at emit time in walk order (axis commands, then the entry's
 * general command).
 */
class OpaqueEmissionPlanContractTest {

    private static String source() throws IOException {
        Path p = Path.of("src/main/java/org/soutalab/facet/vulkan/terrain/lane1/TerrainDrawStage.java");
        if (!Files.exists(p)) {
            p = Path.of("facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/TerrainDrawStage.java");
        }
        return Files.readString(p);
    }

    @Test
    void planIsBuiltAtCacheBuildTime() throws IOException {
        String s = source();
        assertTrue(s.contains("buildOpaquePlans(pose, shadowPass, translucentOnly);"),
                "cache rebuild must build the opaque plans");
        assertTrue(s.contains("private void buildOpaquePlans(CameraPose pose, boolean shadowPass,"
                + " boolean translucentOnly)"), "plan builder must exist");
    }

    @Test
    void shadowKeepMaskComesFromBuildPose() throws IOException {
        String s = source();
        int build = s.indexOf("private void buildOpaquePlans");
        int emit = s.indexOf("private int planEmit");
        String body = s.substring(build, emit);
        assertTrue(body.contains("ShadowCullGpuParams.faceKeepMask(pose)"),
                "plan build must derive the shadow keep mask from the build pose");
        assertTrue(body.contains("shadowPass ? shadowFaceKeepMask : cacheVisMask[i]"),
                "plan build must use the build-time vis masks");
    }

    @Test
    void faceBucketFlagMismatchFallsBackToWalk() throws IOException {
        String s = source();
        assertTrue(s.contains("boolean useOpaquePlan = !translucent && opaquePlanValid"),
                "plan use must be gated on plan validity");
        assertTrue(s.contains("&& faceBucketCulling == opaquePlanFaceBucketCulling;"),
                "plan use must be gated on the recorded faceBucketCulling flag");
    }

    @Test
    void censusIsReplayedFromPlanInWalkOrder() throws IOException {
        String s = source();
        int use = s.indexOf("boolean useOpaquePlan");
        int walk = s.indexOf("for (int e = 0; e < emissionCount; e++) {", use);
        String body = s.substring(use, walk);
        assertTrue(body.contains("System.arraycopy(opaquePlan[layer], 0, packed, 0, planCommands * 4);"),
                "plan path must copy the plan into the packed stream");
        assertTrue(body.contains("opaquePlanEntryAxisStart[layer]"),
                "census replay must walk the per-entry axis ranges");
        assertTrue(body.contains("opaquePlanEntryGeneral[layer]"),
                "census replay must include each entry's general command");
        assertTrue(body.indexOf("noteIssuedCommand") >= 0
                        && body.indexOf("noteIssuedCommand") < body.indexOf("int g = generalIdx[e];"),
                "axis census notes must precede the general note, as in the walk");
    }
}
