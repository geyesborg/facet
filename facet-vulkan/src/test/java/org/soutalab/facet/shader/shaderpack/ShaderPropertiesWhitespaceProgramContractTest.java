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
 * A whitespace-bearing program.<name>.enabled name
 * (program.foo\ bar.enabled - an escaped space in the
 * properties key) stored a phantom conditionally-enabled gate
 * no program lookup can match, while empty/dotted/slash-edged
 * names already refuse in that handler. Plain,
 * dimension-qualified and any-case prefix/suffix forms are
 * unchanged.
 */
class ShaderPropertiesWhitespaceProgramContractTest {

    private static ShaderProperties properties(Path tempDir, String contents) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        return new ShaderProperties(contents, new ShaderPackOptions(graph, Map.of()), List.of(), () -> true);
    }

    @Test
    void whitespaceProgramNamesRefuseLogAndDrop(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir,
                "program.foo\\ bar.enabled=BLOOM\n"
                        + "program.foo\\tbar.enabled=BLOOM\n"
                        + "PROGRAM.foo\\ bar.ENABLED=BLOOM\n");

        assertEquals(Map.of(), properties.getConditionallyEnabledPrograms(),
                "whitespace program names land no gate entry");
        assertEquals(List.of(), properties.getUnknownKeys(), "refused keys are claimed, not unknown");
    }

    @Test
    void plainDimensionQualifiedAndAnyCaseFormsStillLand(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir,
                "program.composite.enabled=BLOOM\n"
                        + "program.world0/composite1.enabled=SHADOW\n"
                        + "PROGRAM.composite2.ENABLED=FOG\n");

        assertEquals(Map.of("composite", "BLOOM", "world0/composite1", "SHADOW",
                        "composite2", "FOG"),
                properties.getConditionallyEnabledPrograms(),
                "plain, dimension-qualified and any-case forms land");
    }
}
