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
 * The {@code variable.}/{@code uniform.} prefixed families matched
 * exact-case only, so {@code VARIABLE.float.myVar} and
 * {@code UNIFORM.float.myUni} were dropped as unknown keys while
 * {@code BLEND.composite} already parses in any case. The known
 * prefix tokens now fold case; type, name and expression keep
 * theirs.
 */
class ShaderPropertiesUppercaseVariableUniformContractTest {

    private static ShaderProperties properties(Path tempDir, String contents) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        return new ShaderProperties(contents, new ShaderPackOptions(graph, Map.of()), List.of(), () -> true);
    }

    @Test
    void uppercaseVariableAndUniformPrefixesParseLikeCanonicalSpellings(@TempDir Path tempDir) {
        ShaderProperties p = properties(tempDir, """
                VARIABLE.float.MyVar=1.0
                Uniform.float.MyUni=2.0
                UNIFORM.vec2.MyVec=vec2(1.0, 2.0)
                """);
        assertEquals(3, p.getCustomUniforms().variableCount());
        assertEquals(List.of(), p.getUnknownKeys(), "claimed uppercase keys must not warn as unknown");
    }

    @Test
    void namesKeepCaseAndAlternateSpellingDuplicates(@TempDir Path tempDir) {
        ShaderProperties p = properties(tempDir, """
                variable.float.MyVar=1.0
                VARIABLE.float.myvar=2.0
                UNIFORM.float.MyVar=3.0
                """);
        assertEquals(2, p.getCustomUniforms().variableCount(),
                "MyVar and myvar are distinct names; the alternate-spelling MyVar is a duplicate");
        assertEquals(List.of(), p.getUnknownKeys());
    }

    @Test
    void canonicalMalformedTypeCaseAndTypoSpellingsAreUnchanged(@TempDir Path tempDir) {
        ShaderProperties p = properties(tempDir, """
                variable.float.canon=1.0
                uniform.float.canonUni=2.0
                VARIABLE.myvar=1.0
                UNIFORM.float=1.0
                VARIABLE.FLOAT.upperType=1.0
                variabl.float.nope=1.0
                unifom.float.nope2=1.0
                """);
        assertEquals(2, p.getCustomUniforms().variableCount(),
                "only the canonical directives land; malformed arity and an uppercase type store nothing");
        assertEquals(List.of("variabl.float.nope", "unifom.float.nope2"), p.getUnknownKeys(),
                "typo prefixes still warn as unknown");
    }
}
