package org.soutalab.facet.forge.terrain;

import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.geometry.PackedAxisQuad;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The atlas cell basis invariant, pinned loudly - in the per-axis form ruled
 * canonical at the BH14 landing (lanechat #21759), replacing BH14-2's original
 * width-basis pin. Each packed cell component is produced and consumed on its
 * OWN axis' basis end to end: the driver seeds {@link AtlasSpriteIndex} with
 * the real atlas width and height, {@code cellFor} scales U by the width and
 * V by the height, the built-in shaders divide by the per-axis
 * {@code fog.atlasCells} (fed from the texture's width and height), and the
 * pack fetch header builds its {@code cells} divisor per axis from
 * {@code atlasSize} - whose feeder reads the atlas allocation's real level-0
 * width and height. The trap this pins against is the one-sided basis move:
 * changing any single seat (producer, feeder, or either consumer) to a
 * different basis breaks V or U on every non-square atlas - the normal case,
 * since the stitcher rounds each dimension to a power of two independently -
 * while looking like a fix. Any basis change must move every seat together,
 * and this test is where it fails first.
 */
class AtlasPerAxisBasisPinTest {

    private static final String DRIVER =
            "forge122/src/main/java/org/soutalab/facet/forge/terrain/FacetTerrainDriver.java";
    private static final String FRONTEND =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java";
    private static final String LANE1_SHADERS =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1Shaders.java";
    private static final String TERRAIN_FETCH =
            "facet-vulkan/src/main/java/org/soutalab/facet/shader/transform/FacetTerrainFetch.java";
    private static final String FRAME_STATE_FEEDER =
            "forge122/src/main/java/org/soutalab/facet/forge/ShaderFrameStateFeeder.java";

    private static String source(String repoRelative) throws Exception {
        return Files.readString(findRepoFile(repoRelative, "../" + repoRelative))
                .replace("\r\n", "\n");
    }

    /** The body of one section: from its declaration marker to the next marker. */
    private static String bodyBetween(String text, String startMarker, String endMarker) {
        int start = text.indexOf(startMarker);
        assertTrue(start >= 0, "marker not found: " + startMarker);
        int end = text.indexOf(endMarker, start + startMarker.length());
        assertTrue(end > start, "end marker not found after: " + startMarker);
        return text.substring(start, end);
    }

    /** Test working directories differ between the module gate and a repo-root run; both shapes are tried. */
    private static Path findRepoFile(String repoRelative, String moduleRelative) {
        for (String candidate : new String[] {repoRelative, moduleRelative, "../" + repoRelative}) {
            Path path = Paths.get(candidate);
            if (Files.exists(path)) {
                return path;
            }
        }
        throw new IllegalStateException("cannot locate " + repoRelative + " from "
                + Paths.get("").toAbsolutePath());
    }

    private static TextureAtlasSprite sprite(float minU, float minV) {
        return new TextureAtlasSprite("minecraft:blocks/basis") {
            @Override
            public float getMinU() {
                return minU;
            }

            @Override
            public float getMinV() {
                return minV;
            }
        };
    }

    @Test
    void theDriverSeedsTheRealWidthAndHeight() throws Exception {
        String driver = source(DRIVER);
        assertTrue(driver.contains("spriteIndex.setAtlasSize(width, height);"),
                "the producer no longer seeds the real width and height: if this is "
                        + "a deliberate basis move, every consumer must move with it");
        assertFalse(driver.contains("setAtlasSize(atlasPx, atlasPx)"),
                "the producer is back to seeding one value in both size slots "
                        + "(the BH14-2 width basis, ruled superseded)");
    }

    @Test
    void theBuiltInConsumerDividesEachComponentByItsOwnAxis() throws Exception {
        String frontend = source(FRONTEND);
        assertTrue(frontend.contains("this.atlasCellsU = atlasWidth / 16.0f;"),
                "atlasCellsU is no longer derived from the atlas width");
        assertTrue(frontend.contains("this.atlasCellsV = atlasHeight / 16.0f;"),
                "atlasCellsV is no longer derived from the atlas height");
        String shaders = source(LANE1_SHADERS);
        // The consumer's spelling moved to a factored reciprocal with the
        // explicit-gradient fetch (NEON-SEAT-BUNDLE S6): 1.0 / vec2 is
        // component-wise in GLSL, so each component is still divided by its
        // OWN axis of fog.atlasCells - the invariant this pin exists for.
        assertTrue(frontend.contains("1.0f / Math.max(atlasCellsU, 1.0f)")
                        && frontend.contains("1.0f / Math.max(atlasCellsV, 1.0f)"),
                "the frontend no longer derives per-axis reciprocals for atlasCellsU and atlasCellsV");
        assertTrue(shaders.contains("fragCellUv = vec2(cellU, cellV) * fog.invAtlasCells;"),
                "the built-in vertex stage no longer reads the per-axis fog.invAtlasCells");
        assertTrue(shaders.contains("fragCellUv + fract(fragLocalUv) * fog.invAtlasCells"),
                "the built-in fragment no longer composes the UV with per-axis fog.invAtlasCells");
        assertFalse(shaders.contains("atlasCellsAcross"),
                "the built-in shaders reference a single across-cells value again "
                        + "(the BH14-2 width basis, ruled superseded)");
    }

    @Test
    void thePackConsumerDividesEachComponentByItsOwnAxis() throws Exception {
        String axisHeader = bodyBetween(source(TERRAIN_FETCH),
                "String AXIS_HEADER", "String GENERAL_HEADER");
        assertTrue(axisHeader.contains("float(max(atlasSize.x / 16, 1))"),
                "the pack axis header's U divisor is no longer the atlas width in cells");
        assertTrue(axisHeader.contains("float(max(atlasSize.y / 16, 1))"),
                "the pack axis header's V divisor is no longer the atlas height in "
                        + "cells: V must divide on its own axis' basis");
        assertFalse(axisHeader.contains("float cellsAcross"),
                "the pack axis header is back to a single scalar cellsAcross divisor "
                        + "(the BH14-2 width basis, ruled superseded)");
    }

    @Test
    void thePackAtlasSizeFeederReadsTheRealAtlasHeight() throws Exception {
        String feeder = source(FRAME_STATE_FEEDER);
        assertTrue(feeder.contains("state.atlasHeight = VulkanTextureRegistry.captureStore()"),
                "the pack atlasSize feeder no longer reads the atlas allocation "
                        + "for the height");
        assertTrue(feeder.contains("GL11.GL_TEXTURE_HEIGHT"),
                "the pack atlasSize height no longer comes from the allocation's "
                        + "recorded level-0 GL_TEXTURE_HEIGHT - atlasSize.y must be "
                        + "the real atlas height for the per-axis consumer to hold");
    }

    /**
     * The arithmetic half, on NON-square atlases (the discriminating shape: on a
     * square atlas both bases agree and nothing is pinned). Seeded the way the
     * driver seeds it - real width and height - the packed cell divided by each
     * axis' own cells returns the sprite's own UV origin exactly. Values stay
     * inside the packed form's cell grid so this pins the basis alone, not the
     * BH14-1 escape (which has its own pins).
     */
    @Test
    void thePerAxisBasisCancelsOutAtTheConsumer() {
        assertCancellation(4096, 2048, 0.25f, 0.5f);
        assertCancellation(8192, 1024, 0.125f, 0.25f);
    }

    private static void assertCancellation(int widthPx, int heightPx, float minU, float minV) {
        AtlasSpriteIndex index = new AtlasSpriteIndex();
        index.setAtlasSize(widthPx, heightPx);
        int packed = index.cellFor(sprite(minU, minV));
        assertEquals(minU, PackedAxisQuad.cellU(packed) / (widthPx / 16.0f), 0.0f,
                "U does not round-trip at " + widthPx + "x" + heightPx);
        assertEquals(minV, PackedAxisQuad.cellV(packed) / (heightPx / 16.0f), 0.0f,
                "V does not round-trip at " + widthPx + "x" + heightPx
                        + ": the producer/consumer per-axis basis no longer cancels");
    }
}
