package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.shader.shaderpack.include.IncludeGraph;
import org.soutalab.facet.shader.shaderpack.option.ShaderPackOptions;

import com.google.common.collect.ImmutableList;

/**
 * A dotted or slash-bearing custom-image sampler name
 * (image.foo = bar.baz / bar/baz ...) stored a phantom sampler no
 * GLSL identifier lookup can match, spending one of the 16 image
 * slots, while the image name itself already refuses empty, dotted
 * and slash forms. Named and none/null sampler forms are unchanged.
 */
class ShaderPropertiesDottedSlashImageSamplerContractTest {

    private static ShaderProperties properties(Path tempDir, String contents) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        return new ShaderProperties(contents, new ShaderPackOptions(graph, Map.of()), List.of(), () -> true);
    }

    @Test
    void dottedSlashImageSamplerNamesRefuseLogAndDrop(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir,
                "image.a = bar.baz rgba rgba16f float false false 64 64\n"
                        + "image.b = bar/baz rgba rgba16f float false false 64 64\n"
                        + "image.c = /bar rgba rgba16f float false false 64 64\n"
                        + "image.d = bar/ rgba rgba16f float false false 64 64\n"
                        + "image.e = mySampler rgba rgba16f float false false 64 64\n");

        assertEquals(1, properties.getCustomImages().size(),
                "only the plain sampler name lands; dotted/slash sampler names land nothing");
        assertEquals(List.of(), properties.getUnknownKeys(), "refused keys are claimed, not unknown");
    }

    @Test
    void namedAndNoneSamplerFormsStillLand(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir,
                "image.a = mySampler rgba rgba16f float false false 64 64\n"
                        + "image.b = none rgba rgba16f float false false 64 64\n"
                        + "image.c = NONE rgba rgba16f float false false 64 64\n"
                        + "IMAGE.d = otherSampler rgba rgba16f float false false 64 64\n");

        assertEquals(4, properties.getCustomImages().size(),
                "named, none/NONE and any-case IMAGE forms land");
    }
}
