package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import javax.imageio.ImageIO;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * R-204, the realistic-shape half: the loader contract test covers a bare zip
 * of loose shader files, but real packs (BSL, Complementary) ship as a zip
 * whose {@code shaders/} tree also carries {@code shaders.properties} with a
 * PNG custom texture, {@code block.properties}, {@code dimension.properties},
 * dimension folders ({@code world0} / {@code world-1}), {@code lib/} include
 * files and a {@code lang/} file - and archivers add explicit directory
 * entries. A zip of that shape must activate through
 * {@link ShaderPackRuntime} exactly as the same content laid out as a folder
 * pack does, and must survive the recompile paths (dimension switch, option
 * apply) that reopen the archive after the first compile closed it.
 */
class ZipPackRealisticShapeContractTest {

    private static final String COMMON_GLSL = """
            // Shared helper included via #include
            vec4 boostColor(vec4 c) {
                return c * vec4(1.0);
            }
            """;

    private static final String TERRAIN_VSH = """
            #version 120
            varying vec2 texcoord;
            varying vec4 tint;
            void main() {
                texcoord = gl_MultiTexCoord0.xy;
                tint = gl_Color;
                gl_Position = ftransform();
            }
            """;

    private static final String TERRAIN_FSH = """
            #version 120
            #include "/lib/common.glsl"
            uniform sampler2D gtexture;
            varying vec2 texcoord;
            varying vec4 tint;
            void main() {
                gl_FragData[0] = boostColor(texture2D(gtexture, texcoord) * tint);
            }
            """;

    private static final String PLAIN_FSH = """
            #version 120
            uniform sampler2D gtexture;
            varying vec2 texcoord;
            varying vec4 tint;
            void main() {
                gl_FragData[0] = texture2D(gtexture, texcoord) * tint;
            }
            """;

    private static final String POST_VSH = """
            #version 120
            varying vec2 texcoord;
            void main() {
                texcoord = gl_MultiTexCoord0.xy;
                gl_Position = ftransform();
            }
            """;

    private static final String POST_FSH = """
            #version 120
            uniform sampler2D colortex0;
            varying vec2 texcoord;
            void main() {
                gl_FragData[0] = texture2D(colortex0, texcoord);
            }
            """;

    private static final String COMPOSITE_FSH = """
            #version 120
            uniform sampler2D colortex0;
            uniform sampler2D colortex7;
            varying vec2 texcoord;
            void main() {
                gl_FragData[0] = texture2D(colortex0, texcoord)
                        + texture2D(colortex7, texcoord);
            }
            """;

    /** The realistic pack's text files, as path under shaders/ -> contents. */
    private static Map<String, String> realisticPackTextFiles() {
        Map<String, String> files = new LinkedHashMap<>();
        // Base program set.
        files.put("shadow.vsh", TERRAIN_VSH);
        files.put("shadow.fsh", PLAIN_FSH);
        files.put("gbuffers_terrain.vsh", TERRAIN_VSH);
        files.put("gbuffers_terrain.fsh", TERRAIN_FSH);
        files.put("gbuffers_water.vsh", TERRAIN_VSH);
        files.put("gbuffers_water.fsh", PLAIN_FSH);
        files.put("gbuffers_entities.vsh", POST_VSH);
        files.put("gbuffers_entities.fsh", PLAIN_FSH);
        files.put("prepare.vsh", POST_VSH);
        files.put("prepare.fsh", POST_FSH);
        files.put("deferred.vsh", POST_VSH);
        files.put("deferred.fsh", POST_FSH);
        files.put("composite.vsh", POST_VSH);
        files.put("composite.fsh", COMPOSITE_FSH);
        files.put("final.vsh", POST_VSH);
        files.put("final.fsh", POST_FSH);
        // The non-program files a real pack carries.
        files.put("lib/common.glsl", COMMON_GLSL);
        files.put("shaders.properties", """
                texture.composite.colortex7=tex/noise.png
                """);
        files.put("block.properties", """
                block.10008 = minecraft:water
                block.10018 = minecraft:leaves
                """);
        files.put("dimension.properties", """
                dimension.world0 = minecraft:overworld
                dimension.world-1 = minecraft:the_nether
                """);
        files.put("lang/en_US.lang", """
                option.test = Test
                """);
        // Dimension folders: world0 carries the full base set (it is the
        // overworld override), world-1 only the terrain pair, as in the
        // loader contract test's folder pack.
        for (String name : new String[] {
                "shadow.vsh", "shadow.fsh", "gbuffers_terrain.vsh", "gbuffers_terrain.fsh",
                "gbuffers_water.vsh", "gbuffers_water.fsh", "gbuffers_entities.vsh",
                "gbuffers_entities.fsh", "prepare.vsh", "prepare.fsh", "deferred.vsh",
                "deferred.fsh", "composite.vsh", "composite.fsh", "final.vsh", "final.fsh"}) {
            files.put("world0/" + name, files.get(name));
        }
        files.put("world-1/gbuffers_terrain.vsh", TERRAIN_VSH);
        files.put("world-1/gbuffers_terrain.fsh", TERRAIN_FSH);
        return files;
    }

    private static byte[] noisePngBytes() throws IOException {
        BufferedImage image = new BufferedImage(2, 2, BufferedImage.TYPE_INT_ARGB);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(image, "png", out);
        return out.toByteArray();
    }

    private static void writeFolderPack(Path packsRoot, String packName) throws IOException {
        Path shaders = packsRoot.resolve(packName).resolve("shaders");
        for (var entry : realisticPackTextFiles().entrySet()) {
            Path target = shaders.resolve(entry.getKey());
            Files.createDirectories(target.getParent());
            Files.writeString(target, entry.getValue(), StandardCharsets.UTF_8);
        }
        Path png = shaders.resolve("tex/noise.png");
        Files.createDirectories(png.getParent());
        Files.write(png, noisePngBytes());
    }

    private static void writeZipPack(Path packsRoot, String packName, String prefix)
            throws IOException {
        Path zipPath = packsRoot.resolve(packName);
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(zipPath))) {
            // Explicit directory entries, as real archivers write them.
            for (String dir : new String[] {
                    "shaders/", "shaders/lib/", "shaders/tex/", "shaders/lang/",
                    "shaders/world0/", "shaders/world-1/"}) {
                zip.putNextEntry(new ZipEntry(prefix + dir));
                zip.closeEntry();
            }
            for (var entry : realisticPackTextFiles().entrySet()) {
                zip.putNextEntry(new ZipEntry(prefix + "shaders/" + entry.getKey()));
                zip.write(entry.getValue().getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
            zip.putNextEntry(new ZipEntry(prefix + "shaders/tex/noise.png"));
            zip.write(noisePngBytes());
            zip.closeEntry();
        }
    }

    @Test
    void realisticZipPackActivatesLikeTheFolderForm(@TempDir Path packsRoot)
            throws IOException {
        writeZipPack(packsRoot, "realistic.zip", "");
        writeFolderPack(packsRoot, "realistic-folder");

        ShaderPackRuntime zipRuntime = new ShaderPackRuntime(packsRoot);
        assertTrue(zipRuntime.activate("realistic.zip"),
                "a zip pack of realistic shape must activate (R-204)");
        assertTrue(zipRuntime.packActive());

        ShaderPackRuntime folderRuntime = new ShaderPackRuntime(packsRoot);
        assertTrue(folderRuntime.activate("realistic-folder"));
        assertTrue(folderRuntime.packActive());

        assertEquals(
                folderRuntime.compiledPack().executionPlan().passes().size(),
                zipRuntime.compiledPack().executionPlan().passes().size(),
                "the zip form must compile to the same ordered pass plan as the folder form");
        assertEquals(
                folderRuntime.compiledPack().executionPlan().renderTargets().size(),
                zipRuntime.compiledPack().executionPlan().renderTargets().size(),
                "the zip form must compile to the same render targets as the folder form");
        assertEquals(10008, zipRuntime.compiledPack().blockSettings()
                        .resolveBlockId(new org.soutalab.facet.shader.shaderpack.materialmap.NamespacedId("minecraft", "water"), 0),
                "block.properties inside the zip must be read like the folder form's");

        // The recompile paths reopen the archive: a dimension switch and an
        // option apply must both keep working after the first compile closed
        // the zip filesystem.
        assertTrue(zipRuntime.noteDimension("minecraft:the_nether"),
                "the zip pack must recompile for the nether folder (R-203/R-204)");
        assertEquals("minecraft:the_nether", zipRuntime.activeDimensionName());
        assertTrue(zipRuntime.applyPendingOptions(),
                "an option apply must recompile the zip pack");

        zipRuntime.deactivate();
        folderRuntime.deactivate();
    }

    @Test
    void wrappedZipPackActivatesThroughTheNestedShadersDirectory(@TempDir Path packsRoot)
            throws IOException {
        // Some distributed zips wrap the pack in a top-level folder:
        // <name>/shaders/... The directory manager's validity check accepts
        // that shape, so activation must too.
        writeZipPack(packsRoot, "wrapped.zip", "WrappedPack/");
        ShaderPackRuntime runtime = new ShaderPackRuntime(packsRoot);
        assertTrue(runtime.isPackValid("wrapped.zip"));
        assertTrue(runtime.activate("wrapped.zip"),
                "a zip whose shaders/ sits under a wrapper folder must activate (R-204)");
        assertTrue(runtime.packActive());
        runtime.deactivate();
    }
}
