package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
 * {@code skipAllRendering} (#2744) was not parsed at all, so a pack
 * declaring it got only the generic unknown-key warning while the full
 * scene rendered underneath its post chain. Slice 1 parses and carries
 * the directive and warns once, through the inert-directives path, that
 * gbuffer rendering is not skipped yet; the honouring slice removes
 * that warning. {@code false} requests exactly the current behaviour
 * and stays silent, like the neighbouring inert toggles.
 */
class ShaderPropertiesSkipAllRenderingInertContractTest {

    private static ShaderProperties properties(Path tempDir, String contents) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        return new ShaderProperties(contents, new ShaderPackOptions(graph, Map.of()), List.of(), () -> true);
    }

    @Test
    void skipAllRenderingTrueWarnsInert(@TempDir Path tempDir) {
        assertEquals(List.of("skipAllRendering=true"),
                properties(tempDir, "skipAllRendering=true\n").getInertDirectives());
        assertEquals(List.of("skipAllRendering=true"),
                properties(tempDir, "skipAllRendering=1\n").getInertDirectives());
        assertEquals(OptionalBoolean.TRUE,
                properties(tempDir, "skipAllRendering=true\n").getSkipAllRendering(),
                "the parsed value still lands; only the warning is new");
        assertTrue(properties(tempDir, "skipAllRendering=true\n").getUnknownKeys().isEmpty(),
                "the key stays claimed, not unknown");
    }

    @Test
    void satisfiedAndGarbledFormsStaySilent(@TempDir Path tempDir) {
        assertTrue(properties(tempDir, "skipAllRendering=false\n").getInertDirectives().isEmpty(),
                "false requests the current full-rendering state");
        assertTrue(properties(tempDir, "skipAllRendering=0\n").getInertDirectives().isEmpty());
        assertEquals(OptionalBoolean.FALSE,
                properties(tempDir, "skipAllRendering=false\n").getSkipAllRendering());
        assertTrue(properties(tempDir, "").getInertDirectives().isEmpty());
        assertTrue(properties(tempDir, "skipAllRendering=maybe\n").getInertDirectives().isEmpty(),
                "garbled value already warns in the boolean handler");
        assertEquals(OptionalBoolean.DEFAULT,
                properties(tempDir, "skipAllRendering=maybe\n").getSkipAllRendering(),
                "garbled value leaves the field unset");
    }

    @Test
    void directiveStrippedByInactiveConditionDoesNotWarn(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir, """
                #if 0
                skipAllRendering=true
                #endif
                """);
        assertTrue(properties.getInertDirectives().isEmpty());
        assertEquals(OptionalBoolean.DEFAULT, properties.getSkipAllRendering());
    }
}
