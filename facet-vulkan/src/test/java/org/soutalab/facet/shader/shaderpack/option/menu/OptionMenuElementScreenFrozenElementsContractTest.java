package org.soutalab.facet.shader.shaderpack.option.menu;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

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
 * A built screen's element table is read by the pack menu for the container's
 * whole life, but it was the live {@code ArrayList} construction filled, so a
 * holder could clear or reorder a screen's rows after the build. The public
 * table is now an unmodifiable view of the backing list; construction -
 * including the container's unused-options dump into a {@code *} screen,
 * which inserts through the backing list - lands exactly as before.
 */
class OptionMenuElementScreenFrozenElementsContractTest {

    private static final String SOURCE = """
            #define BLOOM
            #define SHADOWS
            #define QUALITY 1 //[1 2 3]
            #ifdef BLOOM
            #endif
            #ifdef SHADOWS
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

    private static List<String> optionIds(OptionMenuElementScreen screen) {
        return screen.elements.stream()
                .filter(OptionMenuOptionElement.class::isInstance)
                .map(e -> ((OptionMenuOptionElement) e).optionId)
                .toList();
    }

    @Test
    void builtScreensRefuseMutationAndKeepTheirRows(@TempDir Path root) throws IOException {
        OptionMenuContainer container = container(root,
                "screen=BLOOM [Rest]\nscreen.Rest=SHADOWS QUALITY\n");

        assertEquals(List.of("BLOOM"), optionIds(container.mainScreen));
        assertEquals(List.of("SHADOWS", "QUALITY"), optionIds(container.subScreens.get("Rest")));

        for (OptionMenuElementScreen screen
                : List.of(container.mainScreen, container.subScreens.get("Rest"))) {
            assertThrows(UnsupportedOperationException.class,
                    () -> screen.elements.add(OptionMenuElement.EMPTY));
            assertThrows(UnsupportedOperationException.class,
                    () -> screen.elements.remove(0));
            assertThrows(UnsupportedOperationException.class, screen.elements::clear);
        }

        // Refused writes changed nothing.
        assertEquals(List.of("BLOOM"), optionIds(container.mainScreen));
        assertEquals(List.of("SHADOWS", "QUALITY"), optionIds(container.subScreens.get("Rest")));
    }

    @Test
    void unusedOptionsDumpStillLandsInAStarScreen(@TempDir Path root) throws IOException {
        // The dump inserts through the backing list after the screen's own
        // construction, so the frozen view must still show the dumped rows.
        OptionMenuContainer container = container(root, "screen=BLOOM [Rest]\nscreen.Rest=*\n");

        List<String> rest = optionIds(container.subScreens.get("Rest"));
        assertEquals(List.of("QUALITY", "SHADOWS"), rest.stream().sorted().toList(), rest.toString());
        assertThrows(UnsupportedOperationException.class,
                () -> container.subScreens.get("Rest").elements.clear());
    }
}
