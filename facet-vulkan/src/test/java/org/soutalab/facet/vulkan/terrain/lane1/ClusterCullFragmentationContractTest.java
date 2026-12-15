package org.soutalab.facet.vulkan.terrain.lane1;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * #1748 seat S2 (run fragmentation): both cull shaders (main + shadow twin)
 * must (a) read the canSplit headroom guard atomically and per splittable
 * face — a plain load of counts[region] races with emitCommand's atomicAdd
 * on the same word, and a once-per-invocation snapshot goes stale while
 * other invocations emit — and (b) bridge one isolated culled cluster
 * (gapQuads) instead of flushing the current run at every culled cluster.
 *
 * This is a source-shape contract test: the cull shaders are GLSL text
 * assembled in Java and have no device-free execution path, so the shader
 * source's shape itself is the contract (same basis as
 * TerrainCullStageContractTest).
 */
class ClusterCullFragmentationContractTest {

    @Test
    void canSplitGuardIsAnAtomicPerFaceReadInBothCulls() {
        for (String shader : new String[]{Lane1Shaders.CULL_COMPUTE, Lane1Shaders.SHADOW_CULL_COMPUTE}) {
            assertFalse(shader.contains("bool canSplit = counts[region]"),
                    "canSplit must not be a plain (racy) load of counts[region]");
            assertTrue(shader.contains(
                    "bool canSplit = atomicAdd(counts[region], 0u) + 4096u < 3u * pc.regionStride;"),
                    "canSplit must be re-read atomically per splittable face");
        }
    }

    @Test
    void isolatedCulledClusterIsBridgedInsteadOfSplittingTheRun() {
        for (String shader : new String[]{Lane1Shaders.CULL_COMPUTE, Lane1Shaders.SHADOW_CULL_COMPUTE}) {
            assertTrue(shader.contains("uint gapQuads = 0u;"));
            assertTrue(shader.contains("runQuads += gapQuads + span;"),
                    "a visible cluster after one culled cluster must absorb the gap");
            assertTrue(shader.contains("gapQuads = span;"),
                    "the first culled cluster of a gap must be held, not flushed");
        }
    }
}
