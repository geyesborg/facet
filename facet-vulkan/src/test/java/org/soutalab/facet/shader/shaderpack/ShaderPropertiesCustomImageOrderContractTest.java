package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.shader.shaderpack.include.IncludeGraph;
import org.soutalab.facet.shader.shaderpack.option.ShaderPackOptions;

import com.google.common.collect.ImmutableList;

/**
 * {@code image.*} directives reach the parser in file order
 * ({@link OrderBackedProperties}), and the plan's custom-image list is
 * built by iterating {@code getCustomImages()} in
 * {@code FacetPackCompiler.buildCustomImages}, so the table must keep
 * directive order instead of re-scrambling it into hash-bucket order —
 * the same reason {@code irisCustomTextures} beside it is
 * insertion-ordered. A directive dropped for a name clash leaves the
 * survivors in directive order, and a repeated {@code image.<name>}
 * key (Properties keeps the last value at the first position) updates
 * the value without moving the entry.
 */
class ShaderPropertiesCustomImageOrderContractTest {

    private static ShaderProperties properties(Path tempDir, String contents) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        return new ShaderProperties(contents, new ShaderPackOptions(graph, Map.of()), List.of(), () -> true);
    }

    private static String image(String name) {
        return "image." + name + " = " + name + "Sampler rgba rgba16f float false false 64 64\n";
    }

    @Test
    void customImagesIterateInDirectiveOrder(@TempDir Path tempDir) {
        List<String> names = List.of(
                "zeta", "alpha", "mango", "beta", "quartz", "delta",
                "omega", "gamma", "pixel", "kappa", "voxel", "sigma");
        StringBuilder contents = new StringBuilder();
        for (String name : names) {
            contents.append(image(name));
        }

        ShaderProperties properties = properties(tempDir, contents.toString());

        assertEquals(names, new ArrayList<>(properties.getCustomImages().keySet()),
                "custom images iterate in image.* directive order, not hash-bucket order");
    }

    @Test
    void droppedClashAndRepeatedKeyKeepSurvivorOrder(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir,
                image("first")
                        + image("second")
                        // Claims firstSampler, already claimed by image.first: dropped.
                        + "image.clash = firstSampler rgba rgba16f float false false 32 32\n"
                        + image("third")
                        // Repeated key: last value wins, first position stands.
                        + "image.first = firstSampler rgba rgba16f float false false 128 96\n");

        assertEquals(List.of("first", "second", "third"),
                new ArrayList<>(properties.getCustomImages().keySet()),
                "survivors keep directive order around a dropped clash and a repeated key");
        assertNotNull(properties.getCustomImages().get("first"));
        assertEquals(128, properties.getCustomImages().get("first").width(),
                "the repeated key's last value is the stored one");
        assertEquals(96, properties.getCustomImages().get("first").height());
    }
}
