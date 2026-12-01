package org.soutalab.facet.vulkan.terrain.lane1;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The terrain depth compare is LESS, the vanilla semantics (ZFIGHT-STATIC-HUNT-2026-11-30
 * section 1, settling the item R-136 left undecided as a design question).
 * <p>
 * Vanilla 1.12.2 never calls {@code depthFunc} around its block layers:
 * {@code EntityRenderer.renderWorldPass} sets no depth function before or after the
 * layers and {@code RenderGlobal.renderBlockLayer} touches no depth state, so the
 * {@code GlStateManager} default 513 (LESS) is the state that persists while terrain
 * draws. Both Facet terrain pipeline seats baked LESS_OR_EQUAL instead, which flips
 * the winner of exactly coplanar face pairs (bit-identical depth): vanilla keeps the
 * earlier draw, the baked form kept the later one. This pin keeps the terrain seat
 * at LESS and keeps the pre-fix constant out of the file.
 * <p>
 * The second seat this test used to pin - the pass-through pipeline inside
 * {@code VulkanTerrainPipeline} - was production-dead (its factory had no callers) and
 * was removed in the legacy-zero refactor, so its pin retired with it; Lane 1 is the
 * only terrain pipeline seat left.
 * <p>
 * The pack seat ({@code PackPipelineFactory}) is deliberately not pinned here: its
 * compare feeds the G3 yardstick and stays LESS_OR_EQUAL until the body rules on it
 * after the pack fidelity confirmation leg. The translucent depth-write behaviour is
 * pinned as-is alongside: Lane 1 keeps {@code program.depthWrite()} (vanilla draws
 * its translucent layer with depth writes off). No depth bias is added anywhere in
 * these files - vanilla terrain has none, and adding one would be a divergence of its
 * own (hunt section 2).
 */
class TerrainDepthFuncContractTest {

    private static final String FRONTEND =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java";

    private static String read(String repoRelative) throws IOException {
        // Windows checkouts hand back CRLF; the pins below are written against LF.
        return Files.readString(findRepoFile(repoRelative)).replace("\r\n", "\n");
    }

    private static Path findRepoFile(String repoRelative) {
        Path direct = Paths.get(repoRelative);
        if (Files.exists(direct)) {
            return direct;
        }
        Path fromModule = Paths.get("..").resolve(repoRelative);
        if (Files.exists(fromModule)) {
            return fromModule;
        }
        throw new IllegalStateException("cannot locate " + repoRelative + " from "
                + Paths.get("").toAbsolutePath());
    }

    @Test
    void lane1FrontendBakesLess() throws IOException {
        String frontend = read(FRONTEND);
        assertTrue(frontend.contains(".depthCompareOp(VK10.VK_COMPARE_OP_LESS)"),
                "the Lane 1 terrain pipeline bakes LESS, the vanilla terrain compare");
        assertFalse(frontend.contains("VK_COMPARE_OP_LESS_OR_EQUAL"),
                "the pre-fix baked compare must not return to the Lane 1 terrain seat");
    }

    @Test
    void depthWriteBehaviourIsUntouched() throws IOException {
        assertTrue(read(FRONTEND).contains(".depthWriteEnable(program.depthWrite())"),
                "Lane 1 depth writes stay program-driven (translucent off, the vanilla form)");
    }
}
