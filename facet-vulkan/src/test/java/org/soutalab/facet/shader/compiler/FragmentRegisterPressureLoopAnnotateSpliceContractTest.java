package org.soutalab.facet.shader.compiler;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A marked branch-nested texture loop gets {@code [[dont_unroll]]}
 * spliced into its line by a direct scan instead of
 * {@code Matcher.replaceFirst} allocating a matcher and replacement
 * buffer per marked loop. The rulings are the old anchored pattern's:
 * space/tab indent and the keyword survive, the ASCII-whitespace gap
 * before {@code (} collapses to the replacement's single space, and
 * a line that does not start (after indent) with {@code for} or
 * {@code while} followed by {@code (} returns unchanged — including
 * a line marked from its comment-stripped form whose original text
 * starts with a comment.
 */
class FragmentRegisterPressureLoopAnnotateSpliceContractTest {

    @Test
    void forAndWhileLinesAreAnnotatedInPlace() {
        assertEquals("                    [[dont_unroll]] for (int i = 0; i < 8; i++) {",
                FragmentRegisterPressurePass.annotateLoopStart(
                        "                    for (int i = 0; i < 8; i++) {"));
        assertEquals("\t[[dont_unroll]] while (samples < maxSamples) {",
                FragmentRegisterPressurePass.annotateLoopStart(
                        "\twhile (samples < maxSamples) {"));
        assertEquals("[[dont_unroll]] for (int i = 0;;) {",
                FragmentRegisterPressurePass.annotateLoopStart("for(int i = 0;;) {"));
    }

    @Test
    void asciiWhitespaceGapCollapsesToOneSpace() {
        assertEquals("    [[dont_unroll]] for (int i = 0;;) {",
                FragmentRegisterPressurePass.annotateLoopStart("    for \t\f\u000b (int i = 0;;) {"));
        assertEquals("  [[dont_unroll]] while (cond) {",
                FragmentRegisterPressurePass.annotateLoopStart("  while\r(cond) {"));
    }

    @Test
    void nonMatchingLinesReturnUnchanged() {
        String commentPrefixed = "            /* shadow */ for (int i = 0; i < 8; i++) {";
        assertSame(commentPrefixed,
                FragmentRegisterPressurePass.annotateLoopStart(commentPrefixed));
        String keywordPrefix = "            foreach (sample) {";
        assertSame(keywordPrefix,
                FragmentRegisterPressurePass.annotateLoopStart(keywordPrefix));
        String noParen = "            for each sample in samples {";
        assertSame(noParen, FragmentRegisterPressurePass.annotateLoopStart(noParen));
        String nonAsciiGap = "            for\u00a0(int i = 0;;) {";
        assertSame(nonAsciiGap,
                FragmentRegisterPressurePass.annotateLoopStart(nonAsciiGap));
        String carriageIndent = "\r            for (int i = 0;;) {";
        assertSame(carriageIndent,
                FragmentRegisterPressurePass.annotateLoopStart(carriageIndent));
    }

    @Test
    void tailTextIsCopiedVerbatim() {
        assertEquals("    [[dont_unroll]] for (int i = 0; i < 8; i++) { /* $1 \\ */",
                FragmentRegisterPressurePass.annotateLoopStart(
                        "    for (int i = 0; i < 8; i++) { /* $1 \\ */"));
    }

    @Test
    void commentPrefixedMarkedLoopStaysUnannotatedEndToEnd() {
        String glsl = """
                #version 450
                layout(set = 0, binding = 0) uniform sampler2D tex;
                layout(location = 0) in vec2 uv;
                layout(location = 1) flat in int mat;
                layout(location = 0) out vec4 fragColor;
                void main() {
                    vec4 acc = vec4(0.0);
                    if (mat == 1) {
                        /* shadow */ for (int i = 0; i < 8; i++) {
                            vec2 p = uv + vec2(float(i) * 0.01);
                            vec4 s = textureLod(tex, p, 0.0);
                            s *= 1.5;
                            acc += s;
                        }
                    }
                    fragColor = acc;
                }
                """;
        String out = FragmentRegisterPressurePass.annotateBranchTextureLoops(glsl);
        assertTrue(out.contains("/* shadow */ for (int i = 0; i < 8; i++) {"), out);
        assertTrue(out.contains("#extension GL_EXT_control_flow_attributes : enable"), out);
    }
}
