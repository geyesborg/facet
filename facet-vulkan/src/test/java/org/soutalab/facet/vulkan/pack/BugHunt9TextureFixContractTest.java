package org.soutalab.facet.vulkan.pack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.shader.model.InternalTextureFormat;
import org.soutalab.facet.shader.model.PixelFormat;
import org.soutalab.facet.shader.model.PixelType;
import org.soutalab.facet.shader.model.TextureDefinition;
import org.soutalab.facet.shader.model.TextureType;
import org.soutalab.facet.shader.model.Tri;
import org.soutalab.facet.shader.shaderpack.ShaderProperties;
import org.soutalab.facet.shader.shaderpack.include.IncludeGraph;
import org.soutalab.facet.shader.shaderpack.option.ShaderPackOptions;
import org.soutalab.facet.shader.shaderpack.texture.CustomTextureData;
import org.soutalab.facet.shader.shaderpack.texture.TextureFilteringData;
import org.soutalab.facet.shader.shaderpack.texture.TextureStage;

import com.google.common.collect.ImmutableList;

/**
 * The bug-hunt-9 fix contract. BH9-1: a raw custom texture uploads in its
 * declared shape - target kind, dimensions and byte layout all come from the
 * declaration, never from a square-root guess over the content length - and a
 * declaration whose bytes cannot be copied verbatim is refused by name into
 * the raw-refusal census instead of silently whitening. BH9-2: a malformed
 * texture directive (unknown or lowercase format token, non-numeric size, a
 * segment-less key, a trailing-colon resource value) drops only its own line
 * with a log record; the pack as a whole still loads.
 */
class BugHunt9TextureFixContractTest {

    private static final TextureFilteringData FILTERING = new TextureFilteringData(true, true);

    private static CustomTextureData.RawData2D raw2d(int width, int height, int contentBytes,
                                                     InternalTextureFormat format,
                                                     PixelFormat pixelFormat, PixelType pixelType) {
        return new CustomTextureData.RawData2D(new byte[contentBytes], FILTERING,
                format, pixelFormat, pixelType, width, height);
    }

    // ---------------------------------------------------------------- BH9-1

    @Test
    void nonSquare2dUploadsAtItsDeclaredShape() {
        // 256x64 RGBA8: the old square guess read the 16384 texels as 128x128
        // and row-scrambled the image.
        PackTextures.RawUploadPlan plan = PackTextures.planRawUpload(raw2d(256, 64, 256 * 64 * 4,
                InternalTextureFormat.RGBA8, PixelFormat.RGBA, PixelType.UNSIGNED_BYTE));
        assertTrue(plan.accepted(), "a declared non-square RGBA8 shape uploads: " + plan.refusal());
        assertEquals(TextureType.TEXTURE_2D, plan.type());
        assertEquals(256, plan.width());
        assertEquals(64, plan.height());
        assertEquals(1, plan.depth());
    }

    @Test
    void oneDimensionalLutKeepsItsKindAndWidth() {
        // The old form uploaded a 256-entry LUT as a 16x16 2D image under a
        // sampler1D declaration.
        PackTextures.RawUploadPlan plan = PackTextures.planRawUpload(
                new CustomTextureData.RawData1D(new byte[256 * 4], FILTERING,
                        InternalTextureFormat.RGBA8, PixelFormat.RGBA, PixelType.UNSIGNED_BYTE, 256));
        assertTrue(plan.accepted(), "a declared 1D shape uploads: " + plan.refusal());
        assertEquals(TextureType.TEXTURE_1D, plan.type());
        assertEquals(256, plan.width());
        assertEquals(1, plan.height());
    }

    @Test
    void threeDimensionalAndRectangleKeepTheirKinds() {
        PackTextures.RawUploadPlan volume = PackTextures.planRawUpload(
                new CustomTextureData.RawData3D(new byte[4 * 4 * 4 * 4], FILTERING,
                        InternalTextureFormat.RGBA8, PixelFormat.RGBA, PixelType.UNSIGNED_BYTE,
                        4, 4, 4));
        assertTrue(volume.accepted(), "a declared 3D shape uploads: " + volume.refusal());
        assertEquals(TextureType.TEXTURE_3D, volume.type());
        assertEquals(4, volume.depth());

        PackTextures.RawUploadPlan rect = PackTextures.planRawUpload(
                new CustomTextureData.RawDataRect(new byte[100 * 50 * 4], FILTERING,
                        InternalTextureFormat.RGBA8, PixelFormat.RGBA, PixelType.UNSIGNED_BYTE,
                        100, 50));
        assertTrue(rect.accepted(), "a declared rectangle shape uploads: " + rect.refusal());
        assertEquals(TextureType.TEXTURE_RECTANGLE, rect.type());
        assertEquals(100, rect.width());
        assertEquals(50, rect.height());
    }

    @Test
    void nonRgba8FormatsUploadWhenTheLayoutMatches() {
        // Every one of these went 1x1 white under the old RGBA8-only gate.
        PackTextures.RawUploadPlan r8 = PackTextures.planRawUpload(raw2d(64, 32, 64 * 32,
                InternalTextureFormat.R8, PixelFormat.RED, PixelType.UNSIGNED_BYTE));
        assertTrue(r8.accepted(), "R8 uploads: " + r8.refusal());

        PackTextures.RawUploadPlan halfFloat = PackTextures.planRawUpload(raw2d(8, 8, 8 * 8 * 8,
                InternalTextureFormat.RGBA16F, PixelFormat.RGBA, PixelType.HALF_FLOAT));
        assertTrue(halfFloat.accepted(), "RGBA16F uploads: " + halfFloat.refusal());

        PackTextures.RawUploadPlan floatR = PackTextures.planRawUpload(raw2d(16, 16, 16 * 16 * 4,
                InternalTextureFormat.R32F, PixelFormat.RED, PixelType.FLOAT));
        assertTrue(floatR.accepted(), "R32F uploads: " + floatR.refusal());

        PackTextures.RawUploadPlan packed = PackTextures.planRawUpload(raw2d(4, 4, 4 * 4 * 2,
                InternalTextureFormat.RGB565, PixelFormat.RGB, PixelType.UNSIGNED_SHORT_5_6_5));
        assertTrue(packed.accepted(), "a packed layout uploads: " + packed.refusal());
    }

    @Test
    void layoutMismatchIsRefusedNotScrambled() {
        // RGB data (3 bytes/texel) into the RGBA8-aliased RGB8 storage
        // (4 bytes/texel): the bytes cannot be copied verbatim.
        PackTextures.RawUploadPlan plan = PackTextures.planRawUpload(raw2d(4, 4, 4 * 4 * 3,
                InternalTextureFormat.RGB8, PixelFormat.RGB, PixelType.UNSIGNED_BYTE));
        assertFalse(plan.accepted(), "a layout the storage cannot take verbatim is refused");
        assertTrue(plan.refusal().contains("cannot be copied verbatim"),
                "the refusal names the reason: " + plan.refusal());
    }

    @Test
    void contentLengthAndDimensionsAreValidated() {
        PackTextures.RawUploadPlan shortContent = PackTextures.planRawUpload(raw2d(64, 64, 100,
                InternalTextureFormat.RGBA8, PixelFormat.RGBA, PixelType.UNSIGNED_BYTE));
        assertFalse(shortContent.accepted(), "content shorter than the declared shape is refused");
        assertTrue(shortContent.refusal().contains("declared shape needs"),
                "the refusal names both lengths: " + shortContent.refusal());

        PackTextures.RawUploadPlan zeroWidth = PackTextures.planRawUpload(raw2d(0, 64, 0,
                InternalTextureFormat.RGBA8, PixelFormat.RGBA, PixelType.UNSIGNED_BYTE));
        assertFalse(zeroWidth.accepted(), "a non-positive dimension is refused");
    }

    @Test
    void refusalIsRecordedByNameInTheCensusAndSummary() {
        long before = PackTextures.rawRefusals();
        PackTextures.noteRawRefusal("bh9contracttex", "contract reason");
        assertEquals(before + 1, PackTextures.rawRefusals(),
                "every refusal advances the census count");
        assertTrue(PackTextures.rawRefusalNames().stream()
                        .anyMatch(entry -> entry.contains("bh9contracttex")),
                "the refusal is recorded under the texture's name: "
                        + PackTextures.rawRefusalNames());

        String summary = ShaderPackRuntime.verifySummary();
        assertTrue(summary.contains(" packRawRefusals=" + PackTextures.rawRefusals()),
                "the summary prints the refusal count: " + summary);
        assertTrue(summary.contains(" packRawRefusalNames=" + PackTextures.rawRefusalNames()),
                "the summary prints the refused names: " + summary);
    }

    @Test
    void uploadRawPlansFromTheDeclaration() throws IOException {
        String textures = source("org/soutalab/facet/vulkan/pack/PackTextures.java");
        assertTrue(textures.contains("RawUploadPlan plan = planRawUpload(raw);"),
                "uploadRaw derives its shape from the declaration's plan");
        assertFalse(textures.contains("Math.sqrt"),
                "the square-root shape guess is gone");
        assertTrue(textures.contains("uploadRaw(entry.getKey(), raw)"),
                "the load seat passes the texture's name for the census");
        assertTrue(textures.contains("noteRawRefusal(name, plan.refusal())"),
                "a refused plan is recorded by name before falling back");
    }

    // ---------------------------------------------------------------- BH9-2

    private static ShaderProperties properties(Path tempDir, String contents) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        return new ShaderProperties(contents, new ShaderPackOptions(graph, Map.of()),
                List.of(), () -> false);
    }

    @Test
    void brokenRawLinesDropOnlyThemselves(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir, """
                texture.composite.lower=tex/lut.raw texture_2d rgba8 256 256 rgba unsigned_byte
                texture.composite.badformat=tex/bad.raw TEXTURE_2D NOT_A_FORMAT 64 64 RGBA UNSIGNED_BYTE
                texture.composite.badsize=tex/bad2.raw TEXTURE_2D RGBA8 abc 64 RGBA UNSIGNED_BYTE
                texture.composite.upper=tex/lut2.raw TEXTURE_2D RGBA8 128 128 RGBA UNSIGNED_BYTE
                """);

        // The lowercase line parses (case-normalised like the customTexture.
        // path); the two broken lines are gone; the valid lines survive with
        // their declared sizes intact. Construction itself not throwing is
        // the primary assertion - the old form threw out of the constructor.
        assertEquals(2, properties.getIrisCustomTextures().size(),
                "only the two valid raw definitions survive: "
                        + properties.getIrisCustomTextures().keySet());
        String lowerName = properties.getCustomTexturePatching().get(
                new Tri<>("lower", TextureType.TEXTURE_2D, TextureStage.COMPOSITE_AND_FINAL));
        assertNotNull(lowerName, "the lowercase raw line registers a patching entry");
        TextureDefinition lower = properties.getIrisCustomTextures().get(lowerName);
        assertTrue(lower instanceof TextureDefinition.RawDefinition,
                "the lowercase line stored a raw definition");
        assertEquals(256, ((TextureDefinition.RawDefinition) lower).getSizeX());
        assertEquals(256, ((TextureDefinition.RawDefinition) lower).getSizeY());
        assertNotNull(properties.getCustomTexturePatching().get(
                        new Tri<>("upper", TextureType.TEXTURE_2D, TextureStage.COMPOSITE_AND_FINAL)),
                "the valid line after the broken ones still registers");
        assertNull(properties.getCustomTexturePatching().get(
                        new Tri<>("badformat", TextureType.TEXTURE_2D, TextureStage.COMPOSITE_AND_FINAL)),
                "the unknown-format line registered nothing");
        assertNull(properties.getCustomTexturePatching().get(
                        new Tri<>("badsize", TextureType.TEXTURE_2D, TextureStage.COMPOSITE_AND_FINAL)),
                "the non-numeric-size line registered nothing");
    }

    @Test
    void segmentlessTextureKeyIsSkipped(@TempDir Path tempDir) {
        // texture.<stage> with no sampler segment used to throw
        // StringIndexOutOfBoundsException out of handleTwoArgDirective.
        ShaderProperties properties = properties(tempDir, """
                texture.composite=tex/whatever.png
                texture.composite.colortex7=tex/dirt.png
                """);
        assertNotNull(properties.getCustomTexturePatching().get(
                        new Tri<>("colortex7", TextureType.TEXTURE_2D, TextureStage.COMPOSITE_AND_FINAL)),
                "the well-formed line after the segment-less key still registers");
    }

    @Test
    void directiveParsingSeatsAreGuarded() throws IOException {
        String properties = source("org/soutalab/facet/shader/shaderpack/ShaderProperties.java");
        int helper = properties.indexOf("private static void handleTwoArgDirective");
        int guard = properties.indexOf("endOfPassIndex < 0", helper);
        assertTrue(helper >= 0 && guard > helper,
                "handleTwoArgDirective guards the missing second segment");
        assertFalse(properties.contains("orElseThrow(IllegalArgumentException::new)"),
                "the texture. raw branch no longer throws on unknown formats");

        String pack = source("org/soutalab/facet/shader/shaderpack/ShaderPack.java");
        int readTexture = pack.indexOf("public CustomTextureData readTexture(Path root, String path)");
        int colonGuard = pack.indexOf("resourceParts.length < 2", readTexture);
        assertTrue(readTexture >= 0 && colonGuard > readTexture,
                "readTexture guards the trailing-colon split before indexing parts[1]");
    }

    private static String source(String relative) throws IOException {
        Path direct = Path.of("src/main/java").resolve(relative);
        if (Files.isRegularFile(direct)) {
            return Files.readString(direct);
        }
        return Files.readString(Path.of("facet-vulkan").resolve(direct));
    }
}
