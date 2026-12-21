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
import org.soutalab.facet.shader.shaderpack.include.IncludeGraph;
import org.soutalab.facet.shader.shaderpack.option.ShaderPackOptions;

import com.google.common.collect.ImmutableList;

/**
 * {@code parseCustomImage} and {@code parseBufferObject} split the
 * raw value without stripping, unlike every neighbouring multi-token
 * handler (scale./blend./indirect. and the raw texture form strip
 * first): an escaped leading space yielded a leading empty token
 * that shifted every field, so the image sampler read as absent and
 * the format tokens landed one slot late, and the bufferObject size
 * token was the empty string. Both parsers now strip before
 * splitting; field validation and arity are unchanged.
 */
class ShaderPropertiesLeadingWhitespaceContractTest {

    private static ShaderProperties properties(Path tempDir, String contents) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        return new ShaderProperties(contents, new ShaderPackOptions(graph, Map.of()), List.of(), () -> true);
    }

    @Test
    void leadingWhitespaceImageAndBufferFormsLand(@TempDir Path tempDir) {
        // Explicit strings: "\\ " is the properties escape that keeps
        // a leading space in the value instead of the separator
        // whitespace Properties.load normally skips.
        ShaderProperties properties = properties(tempDir,
                "image.img =\\ imgSampler rgba rgba16f float false false 64 64\n"
                        + "image.rel =\\ relSampler rgba rgba16f float false true 0.5 0.25\n"
                        + "bufferObject.0 =\\ 4096\n"
                        + "bufferObject.1 =\\ 8192 true 0.5 0.25\n");

        assertEquals(2, properties.getCustomImages().size(),
                "leading-whitespace images land: " + properties.getCustomImages().keySet());
        assertEquals("imgSampler", properties.getCustomImages().get("img").samplerName(),
                "sampler is the first field, not shifted into the format slot");
        assertEquals(64, properties.getCustomImages().get("img").width());
        assertTrue(properties.getCustomImages().get("rel").isRelative());
        assertEquals(2, properties.getBufferObjects().size(),
                "leading-whitespace buffer objects land: " + properties.getBufferObjects().keySet());
        assertEquals(4096, properties.getBufferObjects().get(0).size());
        assertFalse(properties.getBufferObjects().get(0).relative());
        assertEquals(8192, properties.getBufferObjects().get(1).size());
        assertTrue(properties.getBufferObjects().get(1).relative());
        assertEquals(List.of(), properties.getUnknownKeys(), "claimed keys must not warn as unknown");
    }

    @Test
    void normalFormsLandAndInvalidTailsStillDrop(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir,
                "image.good = goodSampler rgba rgba16f float false false 32 32\n"
                        + "image.bad =\\ badSampler nope rgba16f float false false 32 32\n"
                        + "bufferObject.0 = 2048\n"
                        + "bufferObject.1 =\\ 4096 junk\n"
                        + "bufferObject.2 =\n");

        assertEquals(1, properties.getCustomImages().size(),
                "only the well-formed image lands: " + properties.getCustomImages().keySet());
        assertNotNull(properties.getCustomImages().get("good"));
        assertEquals(1, properties.getBufferObjects().size(),
                "only the well-formed buffer object lands: " + properties.getBufferObjects().keySet());
        assertTrue(properties.getBufferObjects().containsKey(0));
        assertEquals(List.of(), properties.getUnknownKeys(),
                "refused keys are claimed, not unknown");
    }
}
