package org.soutalab.facet.shader.shaderpack.option.menu;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
 * The special screen tokens are fixed ASCII words, recognised in any ASCII
 * case. A Unicode case fold (dotless i in {@code <profıle>}) is not that
 * word: it stays unresolved, warns, and leaves an empty row like any other
 * mistyped element instead of landing as the profile selector.
 */
class OptionMenuUnicodeCaseFoldContractTest {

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
        ProfileSet profiles = ProfileSet.fromTree(shaderProperties.getProfiles(), options.getOptionSet());
        return new OptionMenuContainer(shaderProperties, options, profiles);
    }

    @Test
    void unicodeFoldProfileTokensAreUnresolved(@TempDir Path root) throws IOException {
        OptionMenuContainer container = container(root,
                "profile.High=BLOOM\nprofile2.High=BLOOM\nscreen=<prof\u0131le> <prof\u0131le2> BLOOM\n");

        List<OptionMenuElement> elements = container.mainScreen.elements;
        assertEquals(3, elements.size(), elements.toString());
        assertSame(OptionMenuElement.EMPTY, elements.get(0), "dotless-i <profile> fold is unresolved");
        assertSame(OptionMenuElement.EMPTY, elements.get(1), "dotless-i <profile2> fold is unresolved");
        assertTrue(elements.get(2) instanceof OptionMenuOptionElement, "named option unchanged");
    }

    @Test
    void asciiCaseSpecialTokensStillResolve(@TempDir Path root) throws IOException {
        OptionMenuContainer container = container(root,
                "profile.High=BLOOM\nprofile2.High=BLOOM\nscreen=<PROFILE> <Profile2> <Empty> BLOOM\n");

        List<OptionMenuElement> elements = container.mainScreen.elements;
        assertEquals(4, elements.size(), elements.toString());
        assertTrue(elements.get(0) instanceof OptionMenuProfileElement, "any-case <PROFILE> resolves");
        assertTrue(elements.get(1) instanceof OptionMenuProfileElement, "any-case <Profile2> resolves");
        assertTrue(ProfileElementTracker.isSecondProfileSet(elements.get(1)), "<Profile2> is the second selector");
        assertSame(OptionMenuElement.EMPTY, elements.get(2), "any-case <Empty> is the empty element");
        assertTrue(elements.get(3) instanceof OptionMenuOptionElement, "named option unchanged");
    }
}
