package org.soutalab.facet.shader.transform;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Contract for the in-place {@code in}-qualifier scan in
 * {@link CompatibilityTransformer}: rewriting the first standalone
 * {@code in} of a synthesized declaration to {@code out} must keep the
 * old {@code replaceFirst("\\bin\\b", "out")} rulings exactly - ASCII
 * word characters flank a non-standalone candidate, the first
 * standalone candidate wins, and a non-ASCII neighbour (whose
 * word-boundary ruling, combining marks included, is the regex's)
 * keeps the regex ruling.
 */
class CompatibilityTransformerInQualifierContractTest {

    @Test
    void standaloneInRewritten() {
        assertEquals("out vec3 vNormal;",
                CompatibilityTransformer.inQualifierToOut("in vec3 vNormal;"));
        assertEquals("layout(location = 0) out vec4 vColor;",
                CompatibilityTransformer.inQualifierToOut("layout(location = 0) in vec4 vColor;"));
        assertEquals("out", CompatibilityTransformer.inQualifierToOut("in"));
        assertEquals("(out)", CompatibilityTransformer.inQualifierToOut("(in)"));
        assertEquals("out\tvec3 v;", CompatibilityTransformer.inQualifierToOut("in\tvec3 v;"));
    }

    @Test
    void flankedCandidatesSkipped() {
        // inout, xin, inx, _in, in_, 1in and in1 are not standalone;
        // the scan moves on to the first candidate that is.
        assertEquals("inout vec3 a; out vec3 b;",
                CompatibilityTransformer.inQualifierToOut("inout vec3 a; in vec3 b;"));
        assertEquals("xin inx _in in_ 1in in1 out vec3 v;",
                CompatibilityTransformer.inQualifierToOut("xin inx _in in_ 1in in1 in vec3 v;"));
        assertEquals("uniform mat4 modelViewMatrix;",
                CompatibilityTransformer.inQualifierToOut("uniform mat4 modelViewMatrix;"));
        assertEquals("", CompatibilityTransformer.inQualifierToOut(""));
        assertEquals("IN vec3 v;", CompatibilityTransformer.inQualifierToOut("IN vec3 v;"));
    }

    @Test
    void firstStandaloneOnly() {
        assertEquals("out vec3 a; in vec3 b;",
                CompatibilityTransformer.inQualifierToOut("in vec3 a; in vec3 b;"));
    }

    @Test
    void nonAsciiNeighbourKeepsRegexRuling() {
        // A non-ASCII letter is not a regex word character here.
        assertEquals("out\u00E9 vec3 v;", CompatibilityTransformer.inQualifierToOut("in\u00E9 vec3 v;"));
        assertEquals("\u00E9out vec3 v;", CompatibilityTransformer.inQualifierToOut("\u00E9in vec3 v;"));
        // A combining mark after in removes the boundary; the same mark
        // before in after a letter keeps it removed, after an
        // underscore it does not - all regex rulings, kept by fallback.
        assertEquals("in\u0301 vec3 v;", CompatibilityTransformer.inQualifierToOut("in\u0301 vec3 v;"));
        assertEquals("a\u0301in vec3 v;", CompatibilityTransformer.inQualifierToOut("a\u0301in vec3 v;"));
        assertEquals("_\u0301out vec3 v;", CompatibilityTransformer.inQualifierToOut("_\u0301in vec3 v;"));
        assertEquals("in_\u0301out vec3 v;", CompatibilityTransformer.inQualifierToOut("in_\u0301in vec3 v;"));
    }
}
