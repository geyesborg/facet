package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.shader.PackMatrixMath;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract tests for shadow-pass performance residuals:
 * <ol>
 *   <li>Frame-level caching of {@code shadowProjection} and {@code shadowProjectionInverse}
 *       in {@link PackLane2Windows} (O(1) per frame instead of per-draw 4x4 inversion).</li>
 *   <li>Single shadow rendering scope in {@link PackFrameExecutor#runShadowStage} when
 *       {@code shadowtex1} is absent.</li>
 *   <li>Per-window Set 0 / Set 1 descriptor bind diffing in
 *       {@link PackFrameExecutor#bindWindowDrawSets}.</li>
 * </ol>
 */
class ShadowPerfResidualsContractTest {

    private static final float[] ORTHO_PROJ_1 = {
            0.0125f, 0, 0, 0,
            0, 0.0125f, 0, 0,
            0, 0, -0.0078125f, 0,
            0, 0, 0.5f, 1.0f
    };

    private static final float[] ORTHO_PROJ_2 = {
            0.00625f, 0, 0, 0,
            0, 0.00625f, 0, 0,
            0, 0, -0.00390625f, 0,
            0, 0, 0.25f, 1.0f
    };

    private static Path repoRoot() {
        Path cwd = Path.of("").toAbsolutePath();
        return Files.isDirectory(cwd.resolve("facet-vulkan")) ? cwd : cwd.getParent();
    }

    private static String read(String repoRelative) throws IOException {
        return Files.readString(repoRoot().resolve(repoRelative)).replace("\r\n", "\n");
    }

    @Test
    void shadowProjectionAndInverseAreCachedOncePerFrameAndMatchDirectInvert() {
        PackLane2Windows windows = new PackLane2Windows(new Lane2CaptureSession(1L));
        float[] expectedInv = new float[16];
        assertTrue(PackMatrixMath.invert(ORTHO_PROJ_1, expectedInv));

        assertTrue(windows.composeShadowProjection(ORTHO_PROJ_1));
        assertArrayEquals(ORTHO_PROJ_1, windows.cachedShadowProjection(), 0.0f);
        assertArrayEquals(expectedInv, windows.cachedShadowProjectionInverse(), 0.0f);
        assertEquals(1, windows.shadowProjectionComputations());

        // Subsequent draws in the same frame reuse the settled projection & inverse.
        assertTrue(windows.composeShadowProjection(ORTHO_PROJ_2));
        assertArrayEquals(ORTHO_PROJ_1, windows.cachedShadowProjection(), 0.0f);
        assertArrayEquals(expectedInv, windows.cachedShadowProjectionInverse(), 0.0f);
        assertEquals(1, windows.shadowProjectionComputations());

        // New frame boundary resets cache.
        windows.bind(null, 0, null, true, true, -1.0f);
        float[] expectedInv2 = new float[16];
        assertTrue(PackMatrixMath.invert(ORTHO_PROJ_2, expectedInv2));
        assertTrue(windows.composeShadowProjectionFromInverse(ORTHO_PROJ_2, expectedInv2));
        assertArrayEquals(ORTHO_PROJ_2, windows.cachedShadowProjection(), 0.0f);
        assertArrayEquals(expectedInv2, windows.cachedShadowProjectionInverse(), 0.0f);
        assertEquals(2, windows.shadowProjectionComputations());
    }

    @Test
    void unavailableOrSingularShadowProjectionSettlesForFrameAndResetsOnUnbind() {
        PackLane2Windows windows = new PackLane2Windows(new Lane2CaptureSession(1L));
        assertFalse(windows.composeShadowProjection(null));
        assertNull(windows.cachedShadowProjection());
        assertNull(windows.cachedShadowProjectionInverse());
        assertFalse(windows.composeShadowProjection(ORTHO_PROJ_1));
        assertEquals(1, windows.shadowProjectionComputations());

        windows.unbind();
        assertTrue(windows.composeShadowProjection(new float[16]));
        assertNull(windows.cachedShadowProjectionInverse(), "singular matrix has no inverse");
        assertEquals(2, windows.shadowProjectionComputations());
    }

    @Test
    void runShadowStageMergesIntoSingleScopeWhenShadowtex1IsAbsent() throws IOException {
        String executor = read("facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackFrameExecutor.java");
        int start = executor.indexOf("private void runShadowStage(");
        int end = executor.indexOf("private void snapshotShadowDepth(", start);
        assertTrue(start >= 0 && end > start);
        String body = executor.substring(start, end);
        assertTrue(body.contains("boolean needsShadowDepthSnapshot = hasShadowTex1 && hasTranslucentShadowWork;")
                        && body.contains("boolean hasShadowTex1 = attachments.has(\"shadowtex1\");"),
                "shadow stage must gate the 2nd rendering scope on shadowtex1 presence and translucent work");
        assertTrue(body.contains("if (needsShadowDepthSnapshot)"),
                "without shadowtex1, opaque and translucent shadow draws share one rendering scope");
    }

    @Test
    void bindWindowDrawSetsDiffsSet0AndSet1AndResetsOnWindowEntry() throws IOException {
        String executor = read("facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackFrameExecutor.java");
        int start = executor.indexOf("boolean bindWindowDrawSets(");
        int end = executor.indexOf("private void createTimestampPool()", start);
        assertTrue(start >= 0 && end > start);
        String body = executor.substring(start, end);
        assertTrue(body.contains("if (!set0Same)") && body.contains("diffWindowSet1 = 0L;"),
                "bindWindowDrawSets must diff Set 0 and invalidate Set 1 when Set 0 changes");
        assertTrue(body.contains("if (set != diffWindowSet1)"),
                "bindWindowDrawSets must diff Set 1 across consecutive draws");
        String windows = read("facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackLane2Windows.java");
        assertTrue(windows.contains("executor.resetWindowBindDiff();"),
                "PackLane2Windows.resetBindDiff must reset executor window descriptor bind diff");
    }
}
