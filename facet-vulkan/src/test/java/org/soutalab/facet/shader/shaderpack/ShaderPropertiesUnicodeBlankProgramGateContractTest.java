package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.shader.shaderpack.include.IncludeGraph;
import org.soutalab.facet.shader.shaderpack.option.ShaderPackOptions;

import com.google.common.collect.ImmutableList;

/**
 * A Unicode-whitespace-only {@code program.<name>.enabled}
 * value was refused as blank by {@code String.isBlank}, even
 * though properties whitespace is ASCII and
 * {@code ProgramEnablement} already asciiTrims: that value is
 * a literal malformed gate downstream and evaluates false.
 * Only an empty/ASCII-blank value still refuses, so no blank
 * duplicate can overwrite a genuine gate with an open gate;
 * named gates are unchanged.
 */
class ShaderPropertiesUnicodeBlankProgramGateContractTest {

    private static ShaderProperties properties(Path tempDir, String contents) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        return new ShaderProperties(contents, new ShaderPackOptions(graph, Map.of()), List.of(), () -> true);
    }

    @Test
    void unicodeWhitespaceOnlyGateIsLiteral(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir,
                "program.composite.enabled=\u2003\n"
                        + "program.composite1.enabled=\u3000\n"
                        + "program.final.enabled=BLOOM\n");

        assertEquals("\u2003", properties.getConditionallyEnabledPrograms().get("composite"),
                "an em-space-only gate stores literal, not blank");
        assertEquals("\u3000", properties.getConditionallyEnabledPrograms().get("composite1"),
                "an ideographic-space-only gate stores literal, not blank");
        assertEquals("BLOOM", properties.getConditionallyEnabledPrograms().get("final"),
                "a named gate lands verbatim");
        assertEquals(3, properties.getConditionallyEnabledPrograms().size());
        assertEquals(List.of(), properties.getUnknownKeys(), "stored keys are claimed, not unknown");
    }

    @Test
    void emptyAndAsciiBlankGatesStillRefuse(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir,
                "program.composite.enabled=false\n"
                        + "PROGRAM.composite.enabled=\n"
                        + "program.composite1.enabled=\\ \n");

        assertEquals("false", properties.getConditionallyEnabledPrograms().get("composite"),
                "an empty any-case duplicate does not overwrite the genuine gate");
        assertFalse(properties.getConditionallyEnabledPrograms().containsKey("composite1"),
                "an ASCII-blank gate stores no entry");
        assertEquals(1, properties.getConditionallyEnabledPrograms().size());
    }
}
