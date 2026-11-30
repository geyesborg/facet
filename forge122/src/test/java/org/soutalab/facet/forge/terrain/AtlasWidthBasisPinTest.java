package org.soutalab.facet.forge.terrain;

import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The BH14-2 width-basis invariant, pinned loudly. Atlas cell V is produced scaled
 * by the atlas WIDTH (the driver seeds {@link AtlasSpriteIndex} with the width in
 * both size slots) and consumed divided by the width in cells on both terrain paths
 * (the built-in shaders' {@code atlasCellsAcross} and the pack fetch header's
 * {@code cellsAcross}), so the scaling cancels and V is correct on non-square
 * atlases - which are the normal case, since the stitcher rounds each atlas
 * dimension to a power of two independently. The trap this pins against is the
 * one-sided "correction": passing the real height to {@code setAtlasSize}, or
 * dividing V by a height-based divisor in either consumer, breaks V on every
 * non-square atlas while looking like a fix. Any change to the basis must move the
 * producer and both consumers together, and this test is where it fails first.
 */
class AtlasWidthBasisPinTest {

    private static final String DRIVER =
            "forge122/src/main/java/org/soutalab/facet/forge/terrain/FacetTerrainDriver.java";
    private static final String ADAPTER =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanBackendAdapter.java";
    private static final String LANE1_SHADERS =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1Shaders.java";
    private static final String TERRAIN_FETCH =
            "facet-vulkan/src/main/java/org/soutalab/facet/shader/transform/FacetTerrainFetch.java";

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
    void theDriverSeedsTheWidthInBothSizeSlots() throws Exception {
        assertTrue(source(DRIVER).contains("spriteIndex.setAtlasSize(atlasPx, atlasPx);"),
                "the producer's width-in-both-slots call shape changed: if this is the "
                        + "deliberate basis move, both consumers must move with it (BH14-2)");
    }

    @Test
    void theBuiltInConsumerDividesBothComponentsByTheWidthBasis() throws Exception {
        assertTrue(source(ADAPTER).contains("this.atlasTexture.width() / 16.0f"),
                "atlasCellsAcross is no longer fed from the atlas texture's width");
        assertTrue(source(LANE1_SHADERS).contains(
                        "(fragCell + fract(fragLocalUv)) / max(fog.atlasCellsAcross, 1.0)"),
                "the built-in fragment no longer divides both cell components by the "
                        + "single width-based atlasCellsAcross");
    }

    @Test
    void thePackConsumerDividesBothComponentsByTheWidthBasis() throws Exception {
        String axisHeader = bodyBetween(source(TERRAIN_FETCH),
                "String AXIS_HEADER", "String GENERAL_HEADER");
        assertTrue(axisHeader.contains("float cellsAcross = float(max(atlasSize.x / 16, 1));"),
                "the pack axis header's cellsAcross is no longer the atlas width in cells");
        assertFalse(axisHeader.contains("atlasSize.y / 16"),
                "the pack axis header now divides by the atlas height: a one-sided "
                        + "height basis on the consumer side breaks V on non-square "
                        + "atlases (BH14-2). The header's own warning comment names "
                        + "atlasSize.y in prose, so the pin matches the divisor form.");
    }

    /**
     * The arithmetic half: seeded the way the driver seeds it (width in both slots),
     * the packed cell divided by the consumer's width-in-cells returns the sprite's
     * own UV origin exactly - the cancellation both consumers rely on. Values stay
     * inside the 256-cell grid so this pins the BH14-2 basis alone, not the BH14-1
     * wrap (which has its own pins).
     */
    @Test
    void theWidthBasisCancelsOutAtTheConsumer() {
        assertCancellation(4096, 0.25f, 0.5f);
        assertCancellation(8192, 0.125f, 0.25f);
    }

    private static void assertCancellation(int widthPx, float minU, float minV) {
        AtlasSpriteIndex index = new AtlasSpriteIndex();
        index.setAtlasSize(widthPx, widthPx);
        int packed = index.cellFor(sprite(minU, minV));
        float cellsAcross = widthPx / 16.0f;
        assertEquals(minU, (packed & 0xFF) / cellsAcross, 0.0f,
                "U does not round-trip at width " + widthPx);
        assertEquals(minV, ((packed >> 8) & 0xFF) / cellsAcross, 0.0f,
                "V does not round-trip at width " + widthPx
                        + ": the producer/consumer width basis no longer cancels (BH14-2)");
    }
}
