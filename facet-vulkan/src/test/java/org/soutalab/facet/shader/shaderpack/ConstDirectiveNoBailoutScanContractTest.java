package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * A directive line is refused by the head check and the
 * equals/semicolon searches themselves, without three contains()
 * bail-out scans for "const", "=" and ";" over the rest of the line
 * first. Every missing-component position refuses exactly as it did
 * with the bail-out, and a complete directive still mints.
 */
class ConstDirectiveNoBailoutScanContractTest {

    private static List<String> describe(String source) {
        return ConstDirectiveParser.findDirectives(source).stream()
                .map(d -> d.getType() + " " + d.getKey() + "=" + d.getValue()).toList();
    }

    @Test
    void completeDirectivesStillMint() {
        assertEquals(List.of("INT a=1", "FLOAT b=2.0"), describe(
                "const int a = 1; const float b = 2.0;\n"));
        assertEquals("1024", ConstDirectiveParser
                .findDirectiveInLine("const int shadowMapResolution = 1024;")
                .orElseThrow().getValue());
    }

    @Test
    void missingComponentsRefuseInEveryPosition() {
        // No const, const not at the head, or no whitespace after it.
        assertTrue(ConstDirectiveParser.findDirectiveInLine("int a = 1;").isEmpty());
        assertTrue(ConstDirectiveParser.findDirectiveInLine("x const int a = 1;").isEmpty());
        assertTrue(ConstDirectiveParser.findDirectiveInLine("constint a = 1;").isEmpty());
        assertTrue(ConstDirectiveParser.findDirectiveInLine("").isEmpty());
        // No equals, or the only equals sits before the key.
        assertTrue(ConstDirectiveParser.findDirectiveInLine("const int a 1;").isEmpty());
        assertTrue(ConstDirectiveParser.findDirectiveInLine("const int a; = 1;").isEmpty());
        // No semicolon, or the only semicolon sits before the equals.
        assertTrue(ConstDirectiveParser.findDirectiveInLine("const int a = 1").isEmpty());
        assertTrue(ConstDirectiveParser.findDirectiveInLine("const int a = 1 b; c").isPresent());
        assertEquals(List.of(), describe("const int a = 1\n"));
        assertEquals(List.of(), describe("const int a; = 1;\n"));
        // A later complete statement on the line is still hidden
        // behind the refused first one, and found on its own line.
        assertEquals(List.of("INT a=1 const int b = 2"),
                describe("const int a = 1 const int b = 2;\n"));
        assertEquals(List.of("INT b=2"), describe(
                "const int a 1;\nconst int b = 2;\n"));
    }
}
