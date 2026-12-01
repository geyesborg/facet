package org.soutalab.facet.forge.terrain;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Source contracts for the R-125 driver seats: the face-table census is noted at the
 * build (with the generation the stamp will quote), the build stamp is noted only where
 * an upload was accepted into residency, and the sprite names ride the same growth event
 * as the texture tables. These seats live inside world-bound methods, so - like the
 * other forge wiring pins - they are pinned by source shape; the census behaviour
 * itself is pinned by the census tests in the vulkan module and by
 * {@link SectionMesherPathCensusTest}.
 */
class R125DriverWiringTest {

    private static final String DRIVER =
            "forge122/src/main/java/org/soutalab/facet/forge/terrain/FacetTerrainDriver.java";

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

    @Test
    void faceTableCensusIsNotedAtTheBuildWithTheGeneration() throws IOException {
        String driver = read(DRIVER);
        int build = driver.indexOf(
                "faceData = ForgeBlockFaceData.build(spriteIndex, configuredPackBlockSettings);");
        int generation = driver.indexOf("faceDataGeneration++;", build);
        int note = driver.indexOf("noteFaceTableCensus(width, height);", build);
        assertTrue(build >= 0 && generation > build && note > generation,
                "the build increments the generation and notes the census, in that order");
        assertTrue(driver.contains("FaceTableCensus.noteBuild("),
                "the census note carries the built table's readings");
        assertTrue(driver.contains("SectionQuadCensus.noteWatchedStates(stateIds);"),
                "the watched state ids for the path census are noted at the same build");
    }

    @Test
    void faceCellsUseBothDimensionsOfTheRecordedAtlasAllocation() throws IOException {
        String driver = read(DRIVER);
        int width = driver.indexOf("textures.textureLevelParameter(atlasId, 0, GL11.GL_TEXTURE_WIDTH)");
        int height = driver.indexOf("textures.textureLevelParameter(atlasId, 0, GL11.GL_TEXTURE_HEIGHT)");
        int set = driver.indexOf("spriteIndex.setAtlasSize(width, height);");
        int build = driver.indexOf("faceData = ForgeBlockFaceData.build", set);
        assertTrue(width >= 0 && height > width && set > height && build > set);
    }

    @Test
    void buildStampIsNotedOnlyForAcceptedUploads() throws IOException {
        String driver = read(DRIVER);
        int resident = driver.indexOf("resident.add(k);");
        int stamp = driver.indexOf("SectionQuadCensus.noteBuildStamp(", resident);
        assertTrue(resident >= 0 && stamp > resident,
                "the stamp follows the residency add, so a refused upload leaves no stamp");
        String stampCall = driver.substring(stamp, Math.min(driver.length(), stamp + 220));
        assertTrue(stampCall.contains("faceDataGeneration"), "the stamp quotes the build generation");
        assertTrue(stampCall.contains("world.getTotalWorldTime()"), "the stamp quotes the world tick");
    }

    @Test
    void spriteNamesRideTheTablePush() throws IOException {
        String driver = read(DRIVER);
        int push = driver.indexOf("backend.facet$setTextureRectTable(spriteIndex.rectTable());");
        int names = driver.indexOf("AtlasRectHashCensus.noteSpriteNames(spriteIndex.spriteNames());", push);
        assertTrue(push >= 0 && names > push,
                "the names are noted with the table push they index");
    }
}
