package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;

/**
 * The in-place UTF-8 fold in {@link GllessLocationHash#hash} must answer
 * exactly what folding {@code getBytes(UTF_8)} answered, for every name
 * shape: the hash is the shared definition between the GL-less location
 * fallback and the program store's hash table, so one differing byte
 * desynchronises queries from writes. The oracle below is that original
 * form, kept in the test.
 */
class GllessLocationHashInPlaceUtf8ContractTest {

    private static int oracle(String name) {
        int hash = 0;
        for (byte b : name.getBytes(StandardCharsets.UTF_8)) {
            hash = 31 * hash + b;
        }
        return hash & 0x3FFFFFFF;
    }

    private static void assertSame(String name) {
        assertEquals(oracle(name), GllessLocationHash.hash(name),
                "hash must match the getBytes form for: " + name);
    }

    @Test
    void pinnedAsciiValuesAreUnchanged() {
        assertEquals(109407362, GllessLocationHash.hash("shift"));
        assertEquals(109250890, GllessLocationHash.hash("scale"));
        assertEquals(114727, GllessLocationHash.hash("tex"));
        assertEquals(575424134, GllessLocationHash.hash("BlurDir"));
        assertEquals(0, GllessLocationHash.hash(""));
        assertSame("Aa");
        assertSame("BB");
        assertSame("missing_uniform");
        assertSame("gl_ModelViewProjectionMatrix");
        assertSame("uniforms[12].diffuse");
    }

    @Test
    void boundaryCodeUnitsFoldAsTheirUtf8Bytes() {
        // Last one-byte, first/last two-byte, first three-byte, last BMP.
        assertSame("\u0000");
        assertSame("\u007F");
        assertSame("\u0080");
        assertSame("\u07FF");
        assertSame("\u0800");
        assertSame("\uFFFF");
        assertSame("a\u0080b\u07FFc\u0800d\uFFFFe");
    }

    @Test
    void nonAsciiNamesFoldAsTheirUtf8Bytes() {
        assertSame("caf\u00E9");
        assertSame("\u00DF");
        assertSame("\u212A"); // Kelvin sign, three UTF-8 bytes
        assertSame("\u20AC"); // euro sign
        assertSame("\u4E2D\u6587");
        assertSame("tex_\u00E9\u4E2D");
    }

    @Test
    void surrogatePairsFoldAsFourUtf8Bytes() {
        assertSame("\uD83D\uDE00"); // emoji, one code point
        assertSame("a\uD800\uDC00b"); // first supplementary code point
        assertSame("\uDBFF\uDFFF"); // last supplementary code point
        assertSame("\uD83D\uDE00\uD83D\uDE01");
    }

    @Test
    void unpairedSurrogatesFoldAsTheReplacementByte() {
        // getBytes(UTF_8) substitutes '?' for a malformed unit; the
        // in-place fold must substitute the same byte, not the
        // three-byte encoding of the surrogate value itself.
        assertSame("\uD800");
        assertSame("\uDC00");
        assertSame("a\uD800b");
        assertSame("a\uDC00b");
        assertSame("\uDC00\uD800"); // reversed pair: two replacements
        assertSame("\uD800\uD800\uDC00"); // first high unpaired, then a pair
        assertEquals(GllessLocationHash.hash("?"), GllessLocationHash.hash("\uD800"));
        assertEquals(GllessLocationHash.hash("??"), GllessLocationHash.hash("\uDC00\uD800"));
    }

    @Test
    void longMixedNameMatchesTheOracle() {
        StringBuilder name = new StringBuilder();
        for (int i = 0; i < 200; i++) {
            name.append("uniform_").append(i).append("_\u00E9\u4E2D\uD83D\uDE00;");
        }
        assertSame(name.toString());
    }
}
