package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.shader.shaderpack.include.IncludeGraph;
import org.soutalab.facet.shader.shaderpack.option.ShaderPackOptions;

import com.google.common.collect.ImmutableList;

/**
 * An empty/blank {@code program.<name>.enabled} value stored a
 * blank gate verbatim, and a blank expression evaluates as an
 * open gate downstream - so an any-case duplicate key
 * ({@code PROGRAM.composite.enabled=} after
 * {@code program.composite.enabled=false}, a distinct
 * Properties key) silently overwrote the genuine gate and ran
 * the program unconditionally. Only a non-blank expression now
 * names a gate; named, dimension-qualified, compound and
 * any-case forms are unchanged.
 */
class ShaderPropertiesEmptyProgramGateContractTest {

    private static ShaderProperties properties(Path tempDir, String contents) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        return new ShaderProperties(contents, new ShaderPackOptions(graph, Map.of()), List.of(), () -> true);
    }

    @Test
    void emptyGateDoesNotOverwriteGenuineGate(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir,
                "program.composite.enabled=false\n"
                        + "PROGRAM.composite.enabled=\n"
                        + "program.composite1.enabled=\\ \n");

        assertEquals("false", properties.getConditionallyEnabledPrograms().get("composite"),
                "an empty any-case duplicate does not overwrite the genuine gate");
        assertFalse(properties.getConditionallyEnabledPrograms().containsKey("composite1"),
                "a blank gate stores no entry");
        assertEquals(1, properties.getConditionallyEnabledPrograms().size());
        assertEquals(List.of(), properties.getUnknownKeys(), "refused keys are claimed, not unknown");
    }

    @Test
    void namedAndCompoundGatesStillLand(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir,
                "program.composite.enabled=BLOOM\n"
                        + "PROGRAM.world0/composite1.ENABLED=FXAA && !RETRO_FILTER\n"
                        + "program.final.enabled=false\n");

        assertEquals("BLOOM", properties.getConditionallyEnabledPrograms().get("composite"),
                "a named gate lands verbatim");
        assertEquals("FXAA && !RETRO_FILTER",
                properties.getConditionallyEnabledPrograms().get("world0/composite1"),
                "a dimension-qualified compound gate with any-case tokens lands verbatim");
        assertEquals("false", properties.getConditionallyEnabledPrograms().get("final"),
                "a literal false gate lands");
        assertEquals(3, properties.getConditionallyEnabledPrograms().size());
    }
}
