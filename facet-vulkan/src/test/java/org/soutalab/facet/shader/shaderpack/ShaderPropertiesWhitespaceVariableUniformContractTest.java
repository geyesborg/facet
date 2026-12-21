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
 * A whitespace-bearing variable./uniform. name
 * (variable.float.foo\ bar, uniform.float.foo\ bar - an escaped
 * space in the properties key) stored a phantom custom
 * variable/uniform no GLSL identifier lookup can match, while
 * extra dotted segments already refuse by arity and slash names
 * already refuse. Named and any-case prefix forms are unchanged.
 */
class ShaderPropertiesWhitespaceVariableUniformContractTest {

    private static ShaderProperties properties(Path tempDir, String contents) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        return new ShaderProperties(contents, new ShaderPackOptions(graph, Map.of()), List.of(), () -> true);
    }

    @Test
    void whitespaceVariableUniformNamesRefuseLogAndDrop(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir,
                "variable.float.foo\\ bar=1.0\n"
                        + "variable.float.foo\\tbar=1.0\n"
                        + "uniform.float.foo\\ bar=2.0\n"
                        + "uniform.float.foo\\tbar=2.0\n");

        assertEquals(0, properties.getCustomUniforms().variableCount(),
                "whitespace variable/uniform names land nothing");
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
