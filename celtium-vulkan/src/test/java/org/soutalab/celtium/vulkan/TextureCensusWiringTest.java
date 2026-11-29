package org.soutalab.celtium.vulkan;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Source contracts for the R-125 texture censuses: the supply notes sit on the same seats
 * as the R-104 mip write census (so a route that writes a level cannot skip the record),
 * the atlas watch is armed before the establishment supply runs, and the verification
 * summary splices all three censuses unconditionally. The mechanisms live inside
 * device-bound methods, so - like {@link MipLevelWriteCensusWiringTest} - these pins are
 * by source shape.
 */
class TextureCensusWiringTest {

    private static final String TEXTURE =
            "celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanGlTexture.java";
    private static final String READ_SIDE =
            "celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/CopyReadSide.java";
    private static final String DIAGNOSTICS =
            "celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/BackendDiagnostics.java";
    private static final String FRONTEND =
            "celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/terrain/lane1/Lane1TerrainFrontend.java";
    private static final String STORE =
            "celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/terrain/lane1/TerrainSectionStore.java";

    private static String read(String repoRelative) throws IOException {
        return Files.readString(findRepoFile(repoRelative));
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
        throw new IllegalStateException("cannot locate " + repoRelative + " from " + Paths.get("").toAbsolutePath());
    }

    private static int occurrences(String text, String needle) {
        int count = 0;
        for (int at = text.indexOf(needle); at >= 0; at = text.indexOf(needle, at + needle.length())) {
            count++;
        }
        return count;
    }

    @Test
    void everyMipWriteSeatAlsoNotesTheRectHashSupply() throws IOException {
        String texture = read(TEXTURE);
        assertTrue(occurrences(texture, "AtlasRectHashCensus.noteSupplyLevel(this, level, pixels, bytes);") == 2,
                "the per-level supply is noted on both the direct and the service route");
        assertTrue(occurrences(texture, "AtlasRectHashCensus.noteSupplyWhole(this, pixels, bytes, this.mipLevels);") == 2,
                "the whole-image supply is noted on both the direct and the service route");
        assertTrue(texture.contains("AtlasRectHashCensus.notePatched(this, depth);"),
                "the patch path marks its reach as patch-supplied");
    }

    @Test
    void atlasWatchIsArmedBeforeTheEstablishmentSupply() throws IOException {
        String readSide = read(READ_SIDE);
        int arm = readSide.indexOf("AtlasRectHashCensus.watchAtlas(atlasId, image);");
        int establish = readSide.indexOf("funnel.celtium$establishAtlasImage(atlasId, image, \"atlas\");");
        assertTrue(arm >= 0 && establish > arm,
                "the watch arms before establishAtlasImage runs the establishment supply");
    }

    @Test
    void verificationSummarySplicesAllThreeCensuses() throws IOException {
        String diagnostics = read(DIAGNOSTICS);
        assertTrue(diagnostics.contains("FaceTableCensus.summary()"), "face table census is spliced");
        assertTrue(diagnostics.contains("SectionQuadCensus.summary()"), "section census is spliced");
        assertTrue(diagnostics.contains("AtlasRectHashCensus.summary(rects)"), "rect hash census is spliced");
        assertTrue(diagnostics.contains("+ \" \" + textureCensusSummary()"),
                "the census fragment rides the verification summary unconditionally");
    }

    @Test
    void frontendRetainsTheRectTableForTheCensus() throws IOException {
        String frontend = read(FRONTEND);
        assertTrue(frontend.contains("textureRectSnapshot = java.util.Arrays.copyOf(rects, count * 4);"),
                "the pushed rect table is retained on the CPU");
        assertTrue(frontend.contains("public float[] textureRectTableSnapshot()"),
                "the retained table is readable by the diagnostics");
    }

    @Test
    void storeReadsBackWatchedSlabsAndClearsOnRemove() throws IOException {
        String store = read(STORE);
        assertTrue(store.contains("SectionQuadCensus.noteSlab(sectionX, sectionY, sectionZ, aggregation, axisCount);"),
                "the store notes the read-back aggregation for watched sections");
        assertTrue(store.contains("PackedAxisQuad.readFrom(axisSegment"),
                "the aggregation reads the stored slab words, not the upload inputs");
        assertTrue(store.contains("SectionQuadCensus.clearSection(sectionX, sectionY, sectionZ);"),
                "removal clears the section's readings");
    }
}
