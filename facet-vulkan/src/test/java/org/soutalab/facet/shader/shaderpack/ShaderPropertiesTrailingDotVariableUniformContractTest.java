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
 * A trailing-dot variable./uniform. key (variable.float.foo.,
 * uniform.float.foo.., variable.float.) split without a limit, so
 * Java discarded the trailing empty segments and the key landed as
 * the genuine foo entry, silently overwriting it depending on order
 * via a distinct Properties key. Named and any-case prefix forms
 * are unchanged.
 */
class ShaderPropertiesTrailingDotVariableUniformContractTest {

    private static ShaderProperties properties(Path tempDir, String contents) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        return new ShaderProperties(contents, new ShaderPackOptions(graph, Map.of()), List.of(), () -> true);
    }

    @Test
    void trailingDotVariableUniformKeysRefuseLogAndDrop(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir,
                "variable.float.foo.=1.0\n"
                        + "variable.float.bar..=1.0\n"
                        + "variable.float.=1.0\n"
                        + "uniform.float.baz.=2.0\n"
                        + "uniform.float.qux..=2.0\n"
                        + "uniform.float.=2.0\n"
                        + "variable.float.myVar=1.0\n");

        assertEquals(1, properties.getCustomUniforms().variableCount(),
                "only the plain variable lands; trailing-dot keys land nothing");
        assertEquals(List.of(), properties.getUnknownKeys(), "refused keys are claimed, not unknown");
    }

    @Test
    void namedAndAnyCaseFormsStillLand(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir,
                "variable.float.myVar=1.0\n"
                        + "uniform.float.myUni=2.0\n"
                        + "VARIABLE.float.otherVar=3.0\n"
                        + "UNIFORM.float.otherUni=4.0\n");

        assertEquals(4, properties.getCustomUniforms().variableCount(),
                "named and any-case variable/uniform forms land");
    }
}
