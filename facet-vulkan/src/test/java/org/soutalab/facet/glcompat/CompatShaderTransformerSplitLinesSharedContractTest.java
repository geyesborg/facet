package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;

import org.junit.jupiter.api.Test;

/**
 * {@code splitLines} delegates to the shared {@code LineSplit}
 * keep-trailing primitive. The ruling is unchanged (the line-break
 * scan contract test pins the break set); these rows pin the routes
 * the delegation adds: a long LF-only source takes the primitive's
 * indexOf walk, so blank runs and trailing empty lines must survive
 * it, and an exotic break late in a long source must still split
 * there instead of being settled by the LF walk.
 */
class CompatShaderTransformerSplitLinesSharedContractTest {

    private static final String PAD =
        "uniform mat4 modelViewMatrix; // padding past the small threshold\n"
            + "uniform mat4 projectionMatrix; // padding past the small threshold\n"
            + "uniform vec3 lightDirection; // padding past the small threshold\n";

    @Test
    void longLfSourceKeepsBlankRunsAndTrailingEmpties() {
        String[] pad = PAD.split("\n", -1);
        assertArrayEquals(
            new String[] {pad[0], pad[1], pad[2], "", "", "void main() {}", "", ""},
            CompatShaderTransformer.splitLines(PAD + "\n\nvoid main() {}\n\n"));
        assertArrayEquals(
            new String[] {pad[0], pad[1], pad[2], "", "", "", ""},
            CompatShaderTransformer.splitLines(PAD + "\n\n\n"));
        assertArrayEquals(
            new String[] {pad[0], pad[1], pad[2], "tail"},
            CompatShaderTransformer.splitLines(PAD + "tail"));
    }

    @Test
    void exoticBreakLateInLongSourceStillSplits() {
        String[] pad = PAD.split("\n", -1);
        assertArrayEquals(
            new String[] {pad[0], pad[1], pad[2], "a", "b", ""},
            CompatShaderTransformer.splitLines(PAD + "a\r\nb\r\n"));
        assertArrayEquals(
            new String[] {pad[0], pad[1], pad[2], "a", "b"},
            CompatShaderTransformer.splitLines(PAD + "a\u2028b"));
        assertArrayEquals(
            new String[] {pad[0], pad[1], pad[2], "a", "", "b", ""},
            CompatShaderTransformer.splitLines(PAD + "a\u000b\u000cb\n"));
    }
}
