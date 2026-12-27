package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import org.junit.jupiter.api.Test;

/**
 * Perf seat 496 (#1822): {@code fixupQualifiers} mapped the legacy
 * {@code attribute}/{@code varying} qualifiers with two full-source regex
 * {@code replaceAll} scans and an intermediate copy between them whenever
 * either literal was present. One in-place pass over the candidate
 * occurrences now does both mappings, keeping the patterns' rulings
 * exactly: a candidate flanked by ASCII word characters is part of a
 * longer identifier and stays untouched, and a non-ASCII flank keeps the
 * regex ruling (combining marks included) via the named fallback.
 */
class CompatShaderTransformerQualifierScanContractTest {

    @Test
    void legacyQualifiersMapInOnePass() {
        String legacy = "attribute vec3 position;\nattribute vec2 uv;\nvarying vec2 vUv;\n";
        assertEquals("in vec3 position;\nin vec2 uv;\nout vec2 vUv;\n",
                CompatShaderTransformer.fixupQualifiers(legacy, false));
        assertEquals("in vec3 position;\nin vec2 uv;\nin vec2 vUv;\n",
                CompatShaderTransformer.fixupQualifiers(legacy, true));
        assertEquals("(in)(out)\n",
                CompatShaderTransformer.fixupQualifiers("(attribute)(varying)\n", false));
        assertEquals("in", CompatShaderTransformer.fixupQualifiers("attribute", true));
        assertEquals("out", CompatShaderTransformer.fixupQualifiers("varying", false));
    }

    @Test
    void flankedCandidatesStayUntouchedAndUncopied() {
        String source = "vec3 attributeCount;\nvec2 myvarying;\nfloat varying2;\n"
                + "int _attribute;\nint attribute_;\n";
        // No standalone candidate: the same reference comes back, proving
        // neither regex scan nor a copy ran.
        assertSame(source, CompatShaderTransformer.fixupQualifiers(source, false));
        assertSame(source, CompatShaderTransformer.fixupQualifiers(source, true));
        String modern = "layout(location = 0) in vec3 position;\n";
        assertSame(modern, CompatShaderTransformer.fixupQualifiers(modern, false));
        String empty = "";
        assertSame(empty, CompatShaderTransformer.fixupQualifiers(empty, true));
    }

    @Test
    void flankedCandidateDoesNotHideALaterStandaloneOne() {
        assertEquals("vec3 attributeCount;\nin vec3 position;\nout vec2 vUv;\n",
                CompatShaderTransformer.fixupQualifiers(
                        "vec3 attributeCount;\nattribute vec3 position;\nvarying vec2 vUv;\n",
                        false));
    }

    @Test
    void nonAsciiFlankKeepsTheRegexRuling() {
        // A combining mark after the qualifier removes the word boundary
        // in the regex ruling, so this candidate is not rewritten.
        assertEquals("varying\u0301 vec2 vUv;\n",
                CompatShaderTransformer.fixupQualifiers("varying\u0301 vec2 vUv;\n", false));
        // A non-ASCII letter before the qualifier is not a word character
        // for the pattern, so the boundary stands and it maps.
        assertEquals("\u00e9in vec3 position;\n",
                CompatShaderTransformer.fixupQualifiers("\u00e9attribute vec3 position;\n", true));
    }
}
