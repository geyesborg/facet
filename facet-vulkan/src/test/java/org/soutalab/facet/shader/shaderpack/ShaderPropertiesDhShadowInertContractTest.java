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
 * {@code dhShadow.enabled=} parsed and was carried on the shadow
 * directives, but no consumer reads it - there is no Distant Horizons
 * shadow seat - so {@code true} read as applied while doing nothing,
 * unlike the neighbouring inert toggles that warn by name. {@code false}
 * requests exactly the fixed state and stays silent.
 */
class ShaderPropertiesDhShadowInertContractTest {

    private static ShaderProperties properties(Path tempDir, String contents) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        return new ShaderProperties(contents, new ShaderPackOptions(graph, Map.of()), List.of(), () -> true);
    }

    @Test
    void dhShadowEnabledTrueWarnsInert(@TempDir Path tempDir) {
        assertEquals(List.of("dhShadow.enabled=true"),
                properties(tempDir, "dhShadow.enabled=true\n").getInertDirectives());
        assertEquals(OptionalBoolean.TRUE,
                properties(tempDir, "dhShadow.enabled=true\n").getDhShadowEnabled(),
                "the parsed value still lands; only the warning is new");
        assertTrue(properties(tempDir, "dhShadow.enabled=true\n").getUnknownKeys().isEmpty(),
                "the key stays claimed, not unknown");
    }

    @Test
    void satisfiedAndGarbledFormsStaySilent(@TempDir Path tempDir) {
        assertTrue(properties(tempDir, "dhShadow.enabled=false\n").getInertDirectives().isEmpty(),
                "false requests the fixed no-DH-shadow state");
        assertTrue(properties(tempDir, "").getInertDirectives().isEmpty());
        assertTrue(properties(tempDir, "dhShadow.enabled=maybe\n").getInertDirectives().isEmpty(),
                "garbled value already warns in the boolean handler");
    }
}
