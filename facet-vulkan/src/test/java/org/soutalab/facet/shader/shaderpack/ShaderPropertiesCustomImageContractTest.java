package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.shader.model.ImageInformation;
import org.soutalab.facet.shader.model.TextureType;
import org.soutalab.facet.shader.shaderpack.include.IncludeGraph;
import org.soutalab.facet.shader.shaderpack.option.ShaderPackOptions;

import com.google.common.collect.ImmutableList;

/**
 * The {@code image.*} dimension tail: the 9-part form honours the
 * {@code relative} flag (relative X/Y scales, absolute depth) instead of
 * always parsing absolute ints and dropping the directive, and a
 * zero/negative/non-finite extent - or a garbled tail past 9 parts - is
 * log-and-dropped at parse instead of being stored and only failing when
 * the plan's {@code CustomImageSpec} constructor throws during pack
 * compile.
 */
class ShaderPropertiesCustomImageContractTest {

    private static ShaderProperties properties(Path tempDir, String contents) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        return new ShaderProperties(contents, new ShaderPackOptions(graph, Map.of()), List.of(), () -> true);
    }

    @Test
    void relative3dCustomImageLands(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir, """
                image.vol = volSampler rgba rgba16f float false true 0.5 0.25 16
                image.abs = absSampler rgba rgba16f float false false 64 32 8
                image.rel2d = relSampler rgba rgba16f float false true 0.5 0.25
                image.line = lineSampler rgba rgba16f float false false 256
                """);

        assertEquals(4, properties.getCustomImages().size());
        ImageInformation vol = properties.getCustomImages().get("vol");
        assertNotNull(vol, "the relative 3D form lands instead of being dropped");
        assertEquals(TextureType.TEXTURE_3D, vol.target());
        assertTrue(vol.isRelative());
        assertEquals(0.5f, vol.relativeWidth());
        assertEquals(0.25f, vol.relativeHeight());
        assertEquals(16, vol.depth(), "depth stays absolute");
        assertEquals(0, vol.width());
        assertEquals(0, vol.height());

        ImageInformation abs = properties.getCustomImages().get("abs");
        assertNotNull(abs);
        assertEquals(TextureType.TEXTURE_3D, abs.target());
        assertFalse(abs.isRelative());
        assertEquals(64, abs.width());
        assertEquals(32, abs.height());
        assertEquals(8, abs.depth());

        ImageInformation rel2d = properties.getCustomImages().get("rel2d");
        assertNotNull(rel2d);
        assertEquals(TextureType.TEXTURE_2D, rel2d.target());
        assertTrue(rel2d.isRelative());
        assertEquals(1, rel2d.depth());

        ImageInformation line = properties.getCustomImages().get("line");
        assertNotNull(line);
        assertEquals(TextureType.TEXTURE_1D, line.target());
        assertEquals(256, line.width());
    }

    @Test
    void nonPositiveOrGarbledDimensionsDropOnlyThatDirective(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir, """
                image.zero2d = s rgba rgba16f float false false 0 512
                image.neg2d = s rgba rgba16f float false false 512 -1
                image.zeroDepth = s rgba rgba16f float false false 64 64 0
                image.negDepth = s rgba rgba16f float false true 0.5 0.5 -16
                image.zeroRel = s rgba rgba16f float false true 0 0.5
                image.negRel = s rgba rgba16f float false true -0.5 0.5 16
                image.nanRel = s rgba rgba16f float false true NaN 0.5
                image.infRel = s rgba rgba16f float false true Infinity 0.5
                image.zero1d = s rgba rgba16f float false false 0
                image.extra = s rgba rgba16f float false false 64 64 16 junk
                image.good = goodSampler rgba rgba16f float false true 0.5 0.5 16
                """);

        assertEquals(1, properties.getCustomImages().size(),
                "only the well-formed directive survives: " + properties.getCustomImages().keySet());
        assertTrue(properties.getCustomImages().containsKey("good"),
                "the well-formed directive after the invalid ones still lands");
    }
}
