package org.soutalab.facet.shader.shaderpack.option.menu;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.shader.shaderpack.ShaderProperties;
import org.soutalab.facet.shader.shaderpack.include.AbsolutePackPath;
import org.soutalab.facet.shader.shaderpack.include.IncludeGraph;
import org.soutalab.facet.shader.shaderpack.option.ProfileSet;
import org.soutalab.facet.shader.shaderpack.option.ShaderPackOptions;

import com.google.common.collect.ImmutableList;

/**
 * A {@code [LINK]} whose target has no {@code screen.<name>=} entry used to
 * drop its row silently (#2780). The container now records each dangling
 * target once, in first-seen order, and warns naming it; declared targets
 * record nothing. The row itself stays dropped at render time.
 */
class DanglingLinkWarnContractTest {

    private static final String SOURCE = """
            #define BLOOM
            #ifdef BLOOM
            #endif
            void main() {}
            """;

    private static OptionMenuContainer container(Path root, String properties) throws IOException {
        Path shaders = root.resolve("shaders");
        Files.createDirectories(shaders);
        Files.writeString(shaders.resolve("composite.fsh"), SOURCE);
        IncludeGraph graph = new IncludeGraph(root,
                ImmutableList.of(AbsolutePackPath.fromAbsolutePath("/shaders/composite.fsh")));
        ShaderPackOptions options = new ShaderPackOptions(graph, Map.of());
        ShaderProperties shaderProperties = new ShaderProperties(properties, options, List.of(), () -> false);
        return new OptionMenuContainer(shaderProperties, options, new ProfileSet(new java.util.LinkedHashMap<>()));
    }

    @Test
    void danglingTargetsRecordedOnceInFirstSeenOrder(@TempDir Path root) throws IOException {
        OptionMenuContainer container = container(root,
                "screen=BLOOM [Missing] [Rest] [Missing] [AlsoMissing]\nscreen.Rest=[Missing] BLOOM\n");

        assertEquals(List.of("Missing", "AlsoMissing"), container.danglingLinkTargets);
    }

    @Test
    void declaredTargetsRecordNothing(@TempDir Path root) throws IOException {
        OptionMenuContainer container = container(root,
                "screen=BLOOM [Rest]\nscreen.Rest=BLOOM\n");

        assertEquals(List.of(), container.danglingLinkTargets);
    }
}
