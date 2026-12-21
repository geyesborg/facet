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
 * A whitespace-bearing profile./profile2./screen. name
 * (profile.foo\ bar, screen.foo\ bar - an escaped space in the
 * properties key) stored a phantom profile or sub-screen no menu
 * entry can select, since references are whitespace-separated
 * tokens, while empty, dotted and slash names already refuse in
 * the shared handler. Named and any-case prefix forms are
 * unchanged.
 */
class ShaderPropertiesWhitespaceProfileScreenContractTest {

    private static ShaderProperties properties(Path tempDir, String contents) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        return new ShaderProperties(contents, new ShaderPackOptions(graph, Map.of()), List.of(), () -> true);
    }

    @Test
    void whitespaceProfileScreenNamesRefuseLogAndDrop(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir,
                "profile.foo\\ bar=OPT_A\n"
                        + "profile.foo\\tbar=OPT_A\n"
                        + "profile2.foo\\ bar=OPT_A\n"
                        + "profile2.foo\\tbar=OPT_A\n"
                        + "screen.foo\\ bar=OPT_A\n"
                        + "screen.foo\\tbar=OPT_A\n");

        assertEquals(Map.of(), properties.getProfiles(), "whitespace profile names land nothing");
        assertEquals(Map.of(), properties.getProfiles2(), "whitespace profile2 names land nothing");
        assertEquals(Map.of(), properties.getSubScreenOptions(), "whitespace screen names land nothing");
        assertEquals(List.of(), properties.getUnknownKeys(), "refused keys are claimed, not unknown");
    }

    @Test
    void namedAndAnyCaseFormsStillLand(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir,
                "profile.High=OPT_A\n"
                        + "PROFILE.Other=OPT_B\n"
                        + "profile2.High=OPT_A\n"
                        + "screen.Sub=OPT_A\n"
                        + "SCREEN.Other=OPT_B\n");

        assertEquals(2, properties.getProfiles().size(), "named and any-case profile forms land");
        assertEquals(1, properties.getProfiles2().size(), "named profile2 form lands");
        assertEquals(2, properties.getSubScreenOptions().size(), "named and any-case screen forms land");
    }
}
