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
 * A dotted name in profile./profile2./screen. (profile.foo.bar,
 * screen.foo.bar) stored the whole dotted name as a phantom
 * profile/sub-screen key no menu entry can select, while empty
 * names in the same handler already refused and
 * program.&lt;name&gt;.enabled refuses a dotted name. Named and
 * any-case prefix forms are unchanged; screen.&lt;name&gt;.columns,
 * claimed by the affixed column-count handler first, is untouched.
 */
class ShaderPropertiesDottedProfileScreenContractTest {

    private static ShaderProperties properties(Path tempDir, String contents) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        return new ShaderProperties(contents, new ShaderPackOptions(graph, Map.of()), List.of(), () -> true);
    }

    @Test
    void dottedProfileAndScreenNamesRefuseLogAndDrop(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir,
                "profile.foo.bar=BLOOM=true\n"
                        + "profile2.foo.bar=BLOOM=true\n"
                        + "screen.foo.bar=BLOOM\n");

        assertTrue(properties.getProfiles().isEmpty(), "dotted profile names store nothing");
        assertTrue(properties.getProfiles2().isEmpty(), "dotted profile2 names store nothing");
        assertTrue(properties.getSubScreenOptions().isEmpty(),
                "dotted screen names store nothing");
        assertEquals(List.of(), properties.getUnknownKeys(), "refused keys are claimed, not unknown");
    }

    @Test
    void namedAnyCaseAndColumnsFormsStillLand(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir,
                "profile.High=BLOOM=true\n"
                        + "PROFILE2.Low=BLOOM=false\n"
                        + "SCREEN.Sub=BLOOM\n"
                        + "screen.Sub.columns=3\n");

        assertEquals(1, properties.getProfiles().size(), "named profile form lands");
        assertEquals(1, properties.getProfiles2().size(), "any-case profile2 form lands");
        assertEquals(1, properties.getSubScreenOptions().size(),
                "any-case screen form lands");
        assertEquals(3, properties.getSubScreenColumnCount().get("Sub"),
                "screen columns form is untouched");
    }
}
