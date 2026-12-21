package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.shader.model.BufferBlendInformation;
import org.soutalab.facet.shader.model.TextureScaleOverride;
import org.soutalab.facet.shader.shaderpack.include.IncludeGraph;
import org.soutalab.facet.shader.shaderpack.option.ShaderPackOptions;

import com.google.common.collect.ImmutableList;

/**
 * Malformed {@code shaders.properties} directives degrade to a log line plus that one directive
 * being dropped, like the neighbouring {@code scale.}/{@code alphaTest.}/blend-factor handlers.
 * The pre-fix seats threw out of the {@link ShaderProperties} constructor for an unknown
 * {@code particles.ordering} value, a non-numeric {@code size.buffer.*} token, and an
 * unresolvable per-buffer blend target, so one typo aborted the whole pack load; a negative
 * {@code colortex-2} target was even accepted as buffer index -2.
 */
class ShaderPropertiesMalformedDirectivesContractTest {

    private static ShaderProperties properties(Path tempDir, String contents) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        return new ShaderProperties(contents, new ShaderPackOptions(graph, Map.of()), List.of(), () -> true);
    }

    @Test
    void unknownParticlesOrderingDropsOnlyThatDirective(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir, """
                particles.ordering = bogus
                size.buffer.colortex0 = 0.5 1.0
                """);

        assertEquals(Optional.empty(), properties.getParticleRenderingSettings(),
                "an unknown ordering value is dropped, not fatal");
        assertTrue(properties.getTextureScaleOverrides().containsKey("colortex0"),
                "the well-formed directive after it still lands");
    }

    @Test
    void particlesOrderingKeyNeedsAnExactMatch(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir, "particles.orderingXYZ = before\n");

        assertEquals(Optional.empty(), properties.getParticleRenderingSettings(),
                "a key that merely starts with particles.ordering is not the directive");
    }

    @Test
    void validParticlesOrderingIsUnchanged(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir, "particles.ordering = before\n");

        assertEquals(Optional.of(ParticleRenderingSettings.BEFORE), properties.getParticleRenderingSettings());
    }

    @Test
    void nonNumericSizeBufferDropsOnlyThatDirective(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir, """
                size.buffer.colortex0 = abc 1.0
                size.buffer.colortex1 = 1e-1 1.0
                size.buffer.colortex2 = 0.5 256
                """);

        assertFalse(properties.getTextureScaleOverrides().containsKey("colortex0"),
                "a non-numeric size token is dropped, not fatal");
        assertFalse(properties.getTextureScaleOverrides().containsKey("colortex1"),
                "an exponent-form size token is dropped, not fatal");
        TextureScaleOverride valid = properties.getTextureScaleOverrides().get("colortex2");
        assertNotNull(valid, "the well-formed size.buffer directive still lands");
        assertTrue(valid.isXRelative);
        assertEquals(0.5f, valid.relativeX);
        assertFalse(valid.isYRelative);
        assertEquals(256, valid.sizeY);
    }

    @Test
    void unknownPerBufferBlendTargetDropsOnlyThatDirective(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir, """
                blend.composite.foo = off
                blend.composite.shadowcolor0 = off
                blend.composite.colortex-1 = off
                blend.composite.colortex-2 = off
                blend.composite.colortex0 = off
                blend.composite.colortex1 = SRC_ALPHA ONE_MINUS_SRC_ALPHA ZERO ONE
                """);

        List<BufferBlendInformation> overrides = properties.getBufferBlendOverrides().get("composite");
        assertNotNull(overrides, "the well-formed per-buffer directives still land");
        assertEquals(2, overrides.size(), "only the well-formed directives survive");
        assertEquals(0, overrides.get(0).getIndex());
        assertNull(overrides.get(0).getBlendMode(), "off stays off");
        assertEquals(1, overrides.get(1).getIndex());
        assertNotNull(overrides.get(1).getBlendMode());
    }

    @Test
    void malformedPerBufferBlendTargetParsesToNull() {
        assertNull(BufferBlendDirective.parse("blend.composite.foo", "off"),
                "an unknown target name drops the directive instead of throwing");
        assertNull(BufferBlendDirective.parse("blend.composite.colortex", "off"),
                "a target with no index drops the directive instead of throwing");
        assertNull(BufferBlendDirective.parse("blend.composite.colortex-2", "off"),
                "a negative target index is rejected, not stored");
        assertNotNull(BufferBlendDirective.parse("blend.composite.gcolor", "off"),
                "a legacy target name still resolves");
        assertEquals(0, BufferBlendDirective.parse("blend.composite.gcolor", "off").index());
    }

    @Test
    void aMalformedUnicodeEscapeDoesNotAbortThePackLoad(@TempDir Path tempDir) {
        // "\\u" followed by non-hex ("\\users") makes Properties.load throw
        // IllegalArgumentException, which is not an IOException and used to escape the constructor.
        ShaderProperties properties = properties(tempDir,
                "size.buffer.colortex0 = 0.5 1.0\ncustomTexture.lut = textures\\C:\\users\\lut.png\nclouds = off\n");

        assertTrue(properties.getTextureScaleOverrides().containsKey("colortex0"),
                "the entries before the bad line are kept");
    }

    @Test
    void aMalformedEscapeInDimensionAndIdMapPropertiesKeepsTheEntriesBeforeIt(@TempDir Path tempDir)
            throws java.io.IOException {
        java.nio.file.Files.writeString(tempDir.resolve("dimension.properties"),
                "dimension.world0 = minecraft:overworld\ndimension.bad = textures\\users\\x\n",
                java.nio.charset.StandardCharsets.ISO_8859_1);
        Optional<java.util.Properties> dimension = ShaderPack.loadPropertiesFile(
                tempDir, "dimension.properties", List.of());
        assertTrue(dimension.isPresent(), "a malformed escape does not discard the file");
        assertEquals("minecraft:overworld", dimension.get().getProperty("dimension.world0"));

        java.nio.file.Files.writeString(tempDir.resolve("block.properties"),
                "block.1 = stone\nblock.2 = textures\\users\\x\n",
                java.nio.charset.StandardCharsets.ISO_8859_1);
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        Optional<java.util.Properties> blocks = IdMap.loadProperties(
                tempDir, "block.properties", new ShaderPackOptions(graph, Map.of()), List.of());
        assertTrue(blocks.isPresent());
        assertEquals("stone", blocks.get().getProperty("block.1"));
    }

    @Test
    void nonPositiveScreenColumnsDropOnlyThatDirective(@TempDir Path tempDir) {
        ShaderProperties zero = properties(tempDir, """
                screen.columns = 0
                screen.FOO.columns = -3
                screen.BAR.columns = 2
                """);
        assertEquals(Optional.empty(), zero.getMainScreenColumnCount(),
                "a zero main column count is dropped, leaving the 2/3 default");
        assertFalse(zero.getSubScreenColumnCount().containsKey("FOO"),
                "a negative sub-screen column count is dropped, not stored");
        assertEquals(2, zero.getSubScreenColumnCount().get("BAR"),
                "the well-formed sub-screen column count still lands");

        ShaderProperties negative = properties(tempDir, "screen.columns = -1\nscreen.FOO.columns = 0\n");
        assertEquals(Optional.empty(), negative.getMainScreenColumnCount(),
                "a negative main column count is dropped, leaving the 2/3 default");
        assertFalse(negative.getSubScreenColumnCount().containsKey("FOO"),
                "a zero sub-screen column count is dropped, not stored");
    }

    @Test
    void absurdScreenColumnsDropOnlyThatDirective(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir, """
                screen.columns = 2147483647
                screen.FOO.columns = 65
                screen.BAR.columns = 64
                screen.BAZ.columns = 3
                """);
        assertEquals(Optional.empty(), properties.getMainScreenColumnCount(),
                "an absurd main column count is dropped, leaving the 2/3 default");
        assertFalse(properties.getSubScreenColumnCount().containsKey("FOO"),
                "a sub-screen column count above the absurd bound is dropped, not stored");
        assertEquals(64, properties.getSubScreenColumnCount().get("BAR"),
                "the bound itself still lands: it is an absurdity guard, not a spec limit");
        assertEquals(3, properties.getSubScreenColumnCount().get("BAZ"),
                "a usual column count still lands");
    }

    @Test
    void alphaTestExtraTokensDropOnlyThatDirective(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir, """
                alphaTest.gbuffers_terrain = GREATER 0.1 junk
                alphaTest.gbuffers_water = LESS 0.5
                alphaTest.composite = off
                """);

        assertFalse(properties.getAlphaTestOverrides().containsKey("gbuffers_terrain"),
                "extra tokens refuse the directive instead of warn-but-apply");
        assertEquals(0.5f, properties.getAlphaTestOverrides().get("gbuffers_water").getReference(),
                "the well-formed directive after it still lands");
        assertNull(properties.getAlphaTestOverrides().get("composite").getAlphaTest(),
                "the off form is unchanged");
    }

    @Test
    void alphaTestNonFiniteReferenceDropsOnlyThatDirective(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir, """
                alphaTest.gbuffers_terrain = GREATER NaN
                alphaTest.gbuffers_water = LESS Infinity
                alphaTest.shadow = GREATER -Infinity
                alphaTest.composite = GREATER 1e999
                alphaTest.prepare = GREATER 0.25
                alphaTest.deferred = LESS 2.0
                alphaTest.final = GREATER -0.5
                """);

        assertFalse(properties.getAlphaTestOverrides().containsKey("gbuffers_terrain"),
                "a NaN reference is refused, not baked as the threshold");
        assertFalse(properties.getAlphaTestOverrides().containsKey("gbuffers_water"),
                "an Infinity reference is refused");
        assertFalse(properties.getAlphaTestOverrides().containsKey("shadow"),
                "a -Infinity reference is refused");
        assertFalse(properties.getAlphaTestOverrides().containsKey("composite"),
                "an overflowing reference (1e999 parses to Infinity) is refused");
        assertEquals(0.25f, properties.getAlphaTestOverrides().get("prepare").getReference(),
                "the well-formed directive after them still lands");
        assertEquals(2.0f, properties.getAlphaTestOverrides().get("deferred").getReference(),
                "a finite reference above 1 stays accepted, as before");
        assertEquals(-0.5f, properties.getAlphaTestOverrides().get("final").getReference(),
                "a finite reference below 0 stays accepted, as before");
    }
}
