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
 * The {@code *} element of a screen dumps the options no screen shows. The main
 * screen is built before the pool of unused options was filled, so every option
 * it already showed was put back in the pool and dumped a second time by a
 * {@code *} in a sub-screen.
 */
class UnusedOptionsDumpContractTest {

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
    void aSubScreenStarDumpsOnlyOptionsNoScreenShows(@TempDir Path root) throws IOException {
        OptionMenuContainer container = container(root, "screen=BLOOM [Rest]\nscreen.Rest=*\n");

        assertEquals(List.of("BLOOM"), optionIds(container.mainScreen));
        List<String> rest = optionIds(container.subScreens.get("Rest"));
        assertEquals(List.of("QUALITY", "SHADOWS"), rest.stream().sorted().toList(), rest.toString());
    }

    @Test
    void aMainScreenStarStillShowsEveryOption(@TempDir Path root) throws IOException {
        OptionMenuContainer container = container(root, "");

        assertEquals(List.of("BLOOM", "QUALITY", "SHADOWS"),
                optionIds(container.mainScreen).stream().sorted().toList());
    }

    @Test
    void optionsOnASubScreenAreNotDumpedAgain(@TempDir Path root) throws IOException {
        OptionMenuContainer container = container(root,
                "screen=[Quality] [Rest]\nscreen.Quality=QUALITY\nscreen.Rest=*\n");

        assertEquals(List.of("QUALITY"), optionIds(container.subScreens.get("Quality")));
        assertEquals(List.of("BLOOM", "SHADOWS"),
                optionIds(container.subScreens.get("Rest")).stream().sorted().toList());
    }

    @Test
    void aStarDumpKeepsBooleansBeforeStrings(@TempDir Path root) throws IOException {
        OptionMenuContainer container = container(root, "screen=*\n");

        // The dump lists the boolean options (some order) then the string
        // options - the set-backed pools must keep that grouping.
        List<String> ids = optionIds(container.mainScreen);
        assertEquals(List.of("BLOOM", "SHADOWS"), ids.subList(0, 2).stream().sorted().toList(),
                ids.toString());
        assertEquals(List.of("QUALITY"), ids.subList(2, 3), ids.toString());
    }

    @Test
    void equalContentStarScreensBothReceiveTheUnusedDump(@TempDir Path root) throws IOException {
        // Both screens queue a list with identical content ([BLOOM]); a map
        // keyed by the list collapsed them to one entry, so only one screen
        // received the unused options.
        OptionMenuContainer container = container(root,
                "screen=[A] [B]\nscreen.A=BLOOM *\nscreen.B=BLOOM *\n");

        List<String> expected = List.of("BLOOM", "SHADOWS", "QUALITY");
        assertEquals(expected, optionIds(container.subScreens.get("A")));
        assertEquals(expected, optionIds(container.subScreens.get("B")));
    }

    @Test
    void starDumpsLandAtEachScreensSlotInDeclarationOrder(@TempDir Path root) throws IOException {
        OptionMenuContainer container = container(root,
                "screen=[A] [B]\nscreen.A=* BLOOM\nscreen.B=BLOOM *\n");

        // The dump is inserted at each screen's own "*" position, with the
        // pool order preserved and neither screen's dump consuming the other.
        assertEquals(List.of("SHADOWS", "QUALITY", "BLOOM"),
                optionIds(container.subScreens.get("A")));
        assertEquals(List.of("BLOOM", "SHADOWS", "QUALITY"),
                optionIds(container.subScreens.get("B")));
    }

    @Test
    void sliderFlagStillResolvesForListedOptions(@TempDir Path root) throws IOException {
        OptionMenuContainer container = container(root, "screen=*\nsliders=BLOOM QUALITY\n");

        Map<String, Boolean> sliderById = new java.util.LinkedHashMap<>();
        for (OptionMenuElement element : container.mainScreen.elements) {
            if (element instanceof OptionMenuOptionElement option) {
                sliderById.put(option.optionId, option.slider);
            }
        }
        assertEquals(Map.of("BLOOM", true, "SHADOWS", false, "QUALITY", true), sliderById);
    }
}
