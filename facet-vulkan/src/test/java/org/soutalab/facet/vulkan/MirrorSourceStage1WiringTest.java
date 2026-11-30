package org.soutalab.facet.vulkan;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import org.junit.jupiter.api.Test;

/**
 * Source-form pins for the glprobe evolution stage-1 mirror changes (design
 * sections 4.1-4.2), in the shape of this class's neighbours: the registry and
 * the texture class cannot be constructed without a Vulkan device, so the
 * wiring is pinned on the source - the property reads at their seats (the
 * instrument index extracts property names from these literal call forms), the
 * cap marker, the watch consultation ahead of both gates, and the two
 * naming-only fixes that give the unnamed upload doors a real GL name.
 */
final class MirrorSourceStage1WiringTest {

    private static final String REGISTRY =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanTextureRegistry.java";
    private static final String TEXTURE =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanGlTexture.java";

    @Test
    void mirrorSourceBoundAndWatchArePropertiesAtTheirSeats() throws IOException {
        String source = read(REGISTRY);

        assertTrue(source.contains("Integer.getInteger(\"facet.debug.mirrorSourceLogLimit\""),
                "the MIRROR_SOURCE line bound is the facet.debug.mirrorSourceLogLimit property");
        assertTrue(source.contains("System.getProperty(\"facet.debug.mirrorSourceWatch\""),
                "the signature watch is the facet.debug.mirrorSourceWatch property");
        assertTrue(source.contains("MIRROR_SOURCE_LOG_DEFAULT = 16"),
                "the default is 16, the bound every run before the property existed was capped by");
    }

    @Test
    void mirrorSourceCapIsMarkedAndTheWatchIsConsultedBeforeBothGates() throws IOException {
        String source = read(REGISTRY);

        assertTrue(source.contains("\"[Facet] FACET_MIRROR_SOURCE_CAP limit=\" + MIRROR_SOURCE_LOG_LIMIT"),
                "the first suppressed line prints the cap marker with the bound in force");
        int census = source.indexOf("facet$noteMirrorSource(int glTextureId, String source, int width, int height,");
        int watch = source.indexOf("MIRROR_SOURCE_WATCH.match(width, height, source)", census);
        int dedup = source.indexOf("source.equals(previous)", census);
        int bound = source.indexOf("this.mirrorSourceLogs >= MIRROR_SOURCE_LOG_LIMIT", census);
        assertTrue(census >= 0 && watch > census, "the census consults the watch");
        assertTrue(watch < dedup && watch < bound,
                "the watch is consulted before the dedup and the bound, so an aimed fill "
                        + "prints past both and spends neither");
        assertTrue(source.contains("\" watch=\" + watched.spec()"),
                "a watched line carries the entry that aimed it");
    }

    @Test
    void captureDoorNamesTheTextureBeforeTheUnnamedUpload() throws IOException {
        String source = read(TEXTURE);

        int method = source.indexOf("public int uploadCapturedLevels(");
        int naming = source.indexOf("noteGlTextureName(glTextureId);", method);
        int upload = source.indexOf("uploadFromImage(baseWidth, baseHeight, levels[0])", method);
        assertTrue(method >= 0 && naming > method,
                "the single-level capture arm names the texture (design 4.1 item 4)");
        assertTrue(naming < upload, "the name is set before the unnamed upload consumes it");
    }

    @Test
    void announcedDoorNamesTheTargetBeforeTheUnnamedUpload() throws IOException {
        String source = read(REGISTRY);

        int method = source.indexOf("public boolean applyAnnouncedTo(");
        int naming = source.indexOf("target.noteGlTextureName(glTextureId);", method);
        int upload = source.indexOf("target.uploadFromImage(", method);
        assertTrue(method >= 0 && naming > method,
                "the announced door names the target before uploading (design 4.1 item 4)");
        assertTrue(naming < upload, "the name is set before the unnamed upload consumes it");
    }

    // -- helpers ----------------------------------------------------------------

    private static String read(String repoRelative) throws IOException {
        return Files.readString(findRepoFile(repoRelative), StandardCharsets.UTF_8);
    }

    /** Test working directories differ between the module gate and a repo-root run; both shapes are tried. */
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
}
