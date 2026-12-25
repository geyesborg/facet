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
 * Sub-screens are declared in shaders.properties order. Both tables on the
 * path - ShaderProperties.subScreenOptions and OptionMenuContainer.subScreens -
 * were HashMaps, so the built screens (and the dangling-link warnings, which
 * promise first-seen order) came out in hash-bucket order instead.
 */
class SubScreenDeclarationOrderContractTest {

    private static final String SOURCE = """
            #define BLOOM
            #ifdef BLOOM
            #endif
            void main() {}
            """;

    // Declaration order chosen so hash-bucket order differs from it.
    private static final List<String> SCREENS = List.of(
            "Quality", "Shadows", "Bloom", "Water", "Sky", "Fog",
            "Lighting", "Reflections", "Terrain", "Entities", "Weather", "Post");

    private record Menu(ShaderProperties properties, OptionMenuContainer container) {
    }

    private static Menu menu(Path root, String properties) throws IOException {
        Path shaders = root.resolve("shaders");
        Files.createDirectories(shaders);
        Files.writeString(shaders.resolve("composite.fsh"), SOURCE);
        IncludeGraph graph = new IncludeGraph(root,
                ImmutableList.of(AbsolutePackPath.fromAbsolutePath("/shaders/composite.fsh")));
        ShaderPackOptions options = new ShaderPackOptions(graph, Map.of());
        ShaderProperties shaderProperties = new ShaderProperties(properties, options, List.of(), () -> false);
        return new Menu(shaderProperties,
                new OptionMenuContainer(shaderProperties, options, new ProfileSet(new java.util.LinkedHashMap<>())));
    }

    private static String properties(String subScreenBody) {
        StringBuilder text = new StringBuilder("screen=");
        for (String screen : SCREENS) {
            text.append('[').append(screen).append("] ");
        }
        text.append('\n');
        for (String screen : SCREENS) {
            text.append("screen.").append(screen).append('=').append(subScreenBody).append('\n');
        }
        return text.toString();
    }

    @Test
    void subScreensKeepDeclarationOrderEndToEnd(@TempDir Path root) throws IOException {
        Menu menu = menu(root, properties("BLOOM"));

        assertEquals(SCREENS, List.copyOf(menu.properties().getSubScreenOptions().keySet()));
        assertEquals(SCREENS, List.copyOf(menu.container().subScreens.keySet()));
        // Every declared screen still resolves by name.
        for (String screen : SCREENS) {
            assertEquals(List.of("BLOOM"),
                    menu.container().subScreens.get(screen).elements.stream()
                            .filter(OptionMenuOptionElement.class::isInstance)
                            .map(e -> ((OptionMenuOptionElement) e).optionId)
                            .toList(),
                    screen);
        }
        assertEquals(List.of(), menu.container().danglingLinkTargets);
    }

    @Test
    void danglingLinkTargetsAreFirstSeenInDeclarationOrder(@TempDir Path root) throws IOException {
        StringBuilder text = new StringBuilder("screen=");
        for (String screen : SCREENS) {
            text.append('[').append(screen).append("] ");
        }
        text.append('\n');
        for (String screen : SCREENS) {
            text.append("screen.").append(screen).append("=[Missing").append(screen).append("]\n");
        }
        Menu menu = menu(root, text.toString());

        assertEquals(SCREENS.stream().map(s -> "Missing" + s).toList(),
                menu.container().danglingLinkTargets);
    }
}
