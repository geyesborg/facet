package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import org.junit.jupiter.api.Test;

/**
 * Perf seat 196 (#1822): {@code fixupQualifiers} ran two full-source regex
 * {@code replaceAll} scans on every AST-serialized shader, even though each
 * pattern requires its literal qualifier name ({@code attribute},
 * {@code varying}) and modern serialized output mentions neither. A scan
 * whose literal is absent is now skipped; when the literal is present the
 * original pattern still decides, so longer identifiers containing it stay
 * untouched exactly as before.
 */
class CompatShaderTransformerQualifierAbsentLiteralScanContractTest {

    @Test
    void absentQualifierLiteralsReturnTheSameSourceWithoutScanning() {
        String modern = """
                #version 450
                layout(location = 0) in vec3 position;
                layout(location = 0) out vec2 uv;
                void main() {
                    uv = position.xy;
                }
                """;
        // Same reference back proves both scans were skipped, either stage.
        assertSame(modern, CompatShaderTransformer.fixupQualifiers(modern, false));
        assertSame(modern, CompatShaderTransformer.fixupQualifiers(modern, true));

        // Case matters: capitalised near-misses are not the required literals.
        String nearMiss = "Attribute vec3 a;\nVARYING vec2 b;\n";
        assertSame(nearMiss, CompatShaderTransformer.fixupQualifiers(nearMiss, false));

        String empty = "";
        assertSame(empty, CompatShaderTransformer.fixupQualifiers(empty, true));
    }

    @Test
    void presentQualifierLiteralsStillMapExactlyAsBefore() {
        String legacy = "attribute vec3 position;\nattribute vec2 uv;\nvarying vec2 vUv;\n";
        assertEquals("in vec3 position;\nin vec2 uv;\nout vec2 vUv;\n",
                CompatShaderTransformer.fixupQualifiers(legacy, false));
        assertEquals("in vec3 position;\nin vec2 uv;\nin vec2 vUv;\n",
                CompatShaderTransformer.fixupQualifiers(legacy, true));

        // Only one qualifier present: that one maps, the other scan is skipped.
        assertEquals("in vec3 position;\n",
                CompatShaderTransformer.fixupQualifiers("attribute vec3 position;\n", true));
        assertEquals("out vec2 vUv;\n",
                CompatShaderTransformer.fixupQualifiers("varying vec2 vUv;\n", false));
        // Punctuation-adjacent qualifiers are word-boundary matches, as before.
        assertEquals("(in)(out)\n",
                CompatShaderTransformer.fixupQualifiers("(attribute)(varying)\n", false));
    }

    @Test
    void presentLiteralInsideALongerIdentifierIsLeftUntouched() {
        // The literal is present, so the scan runs, but the word-boundary
        // pattern still rejects longer and prefixed identifiers.
        String source = "vec3 attributeCount;\nvec2 myvarying;\nfloat varying2;\n";
        assertEquals(source, CompatShaderTransformer.fixupQualifiers(source, false));
        assertEquals(source, CompatShaderTransformer.fixupQualifiers(source, true));
    }
}
