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
 * A slash in a profile./profile2./screen. name (profile.foo/bar,
 * screen.foo/) stored the whole slash-bearing name as a phantom
 * profile/sub-screen key no menu entry can select, while empty and
 * dotted names in the shared prefixed-list handler already refused.
 * A profile/screen name has no dimension-qualified form, so any
 * slash is malformed. Named and any-case prefix forms, and
 * screen.<name>.columns, are unchanged.
 */
class ShaderPropertiesSlashProfileScreenContractTest {

    private static ShaderProperties properties(Path tempDir, String contents) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        return new ShaderProperties(contents, new ShaderPackOptions(graph, Map.of()), List.of(), () -> true);
    }

    @Test
    void slashProfileAndScreenNamesRefuseLogAndDrop(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir,
                "profile.foo/bar=SHADOWS\n"
                        + "profile2./foo=SHADOWS\n"
                        + "screen.foo/=SHADOWS\n");

        assertTrue(properties.getProfiles().isEmpty(), "slash profile names store nothing");
        assertTrue(properties.getProfiles2().isEmpty(), "slash profile2 names store nothing");
        assertTrue(properties.getSubScreenOptions().isEmpty(), "slash screen names store nothing");
        assertEquals(List.of(), properties.getUnknownKeys(), "refused keys are claimed, not unknown");
    }

    @Test
    void namedAnyCaseAndColumnsFormsStillLand(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir,
                "profile.High=SHADOWS\n"
                        + "SCREEN.Sub=SHADOWS\n"
                        + "screen.Sub.columns=2\n");

        assertEquals(1, properties.getProfiles().size(), "named profile form lands");
        assertEquals(1, properties.getSubScreenOptions().size(), "any-case screen form lands");
        assertEquals(1, properties.getSubScreenColumnCount().size(), "screen columns form lands");
    }
}
