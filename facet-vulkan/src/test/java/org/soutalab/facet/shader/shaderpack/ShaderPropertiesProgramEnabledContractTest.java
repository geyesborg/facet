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
 * A malformed {@code program.*} key degrades to a log line plus that one
 * directive being dropped. The pre-fix handler substringed up to the second
 * dot without checking: {@code program.composite} (no {@code .enabled})
 * threw out of the {@link ShaderProperties} constructor and aborted the
 * whole pack load, while {@code program.composite.foo} and
 * {@code program.composite.enabled.extra} were silently stored as
 * composite's gate, overwriting the genuine entry depending on file order.
 */
class ShaderPropertiesProgramEnabledContractTest {

    private static ShaderProperties properties(Path tempDir, String contents) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        return new ShaderProperties(contents, new ShaderPackOptions(graph, Map.of()), List.of(), () -> true);
    }

    @Test
    void missingEnabledSuffixDropsOnlyThatDirective(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir, """
                program.composite = BLOOM
                program.composite1.enabled = BLOOM
                """);

        assertFalse(properties.getConditionallyEnabledPrograms().containsKey("composite"),
                "a key without the .enabled suffix is dropped, not fatal");
        assertEquals("BLOOM", properties.getConditionallyEnabledPrograms().get("composite1"),
                "the well-formed gate after it still lands");
    }

    @Test
    void nonEnabledSuffixDoesNotBecomeTheGate(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir, """
                program.composite.enabled = BLOOM
                program.composite.foo = false
                program.composite.enabled.extra = false
                """);

        assertEquals("BLOOM", properties.getConditionallyEnabledPrograms().get("composite"),
                "only the exact .enabled form gates the program");
        assertEquals(1, properties.getConditionallyEnabledPrograms().size());
    }

    @Test
    void nonEnabledSuffixBeforeTheGateDoesNotShadowIt(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir, """
                program.composite.foo = false
                program.composite.enabled = BLOOM
                """);

        assertEquals("BLOOM", properties.getConditionallyEnabledPrograms().get("composite"));
        assertEquals(1, properties.getConditionallyEnabledPrograms().size());
    }

    @Test
    void emptyProgramNameIsDropped(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir, "program..enabled = false\n");

        assertEquals(0, properties.getConditionallyEnabledPrograms().size(),
                "an empty program name is not stored");
    }

    @Test
    void dimensionQualifiedGateIsUnchanged(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir, """
                program.world0/composite.enabled = BLOOM
                program.world-1/composite1.enabled = false
                """);

        assertEquals("BLOOM", properties.getConditionallyEnabledPrograms().get("world0/composite"));
        assertEquals("false", properties.getConditionallyEnabledPrograms().get("world-1/composite1"));
    }
}
