package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import org.junit.jupiter.api.Test;

/**
 * Perf seat 209 (#1822): {@code transformInternal} ran the
 * {@code main(void)} regex {@code replaceAll} over every transformed shader,
 * scanning and copying the whole source even for the common
 * {@code void main()} spelling, where nothing can match. The rewrite is now
 * skipped unless a {@code void} sits after {@code main(} (skipping only the
 * whitespace the pattern allows); when that shape is present the original
 * pattern still decides, so its rulings stay exactly as before.
 */
class CompatShaderTransformerMainVoidGuardContractTest {

    @Test
    void commonVoidMainSpellingReturnsTheSameSourceWithoutScanning() {
        String modern = """
                #version 330 core
                layout(location = 0) out vec4 color;
                void helper() {
                }
                void main() {
                    helper();
                    color = vec4(1.0);
                }
                """;
        // Same reference back proves the regex scan and copy were skipped.
        assertSame(modern, CompatShaderTransformer.normalizeMainVoidParameters(modern));

        // A void parameter on another function is not the main(void) shape.
        String otherVoid = "void helper(void) {\n}\nvoid main() {\n}\n";
        assertSame(otherVoid, CompatShaderTransformer.normalizeMainVoidParameters(otherVoid));

        // Whitespace the pattern does not allow cannot bridge main and void.
        String formFeed = "void main(\fvoid) {\n}\n";
        assertSame(formFeed, CompatShaderTransformer.normalizeMainVoidParameters(formFeed));

        String empty = "";
        assertSame(empty, CompatShaderTransformer.normalizeMainVoidParameters(empty));
    }

    @Test
    void mainVoidSpellingsStillRewriteExactlyAsBefore() {
        assertEquals("void main() {\n}\n",
                CompatShaderTransformer.normalizeMainVoidParameters("void main(void) {\n}\n"));
        assertEquals("void main() {\n}\n",
                CompatShaderTransformer.normalizeMainVoidParameters("void main ( void ) {\n}\n"));
        assertEquals("void main() {\n}\n",
                CompatShaderTransformer.normalizeMainVoidParameters("void main\n(\r\n\tvoid\t) {\n}\n"));
        // Every occurrence is rewritten, as replaceAll did.
        assertEquals("main(); main();\n",
                CompatShaderTransformer.normalizeMainVoidParameters("main(void); main(void);\n"));
        // A later real match is found past an earlier unrelated void.
        assertEquals("void helper(void) {}\nvoid main() {}\n",
                CompatShaderTransformer.normalizeMainVoidParameters(
                        "void helper(void) {}\nvoid main(void) {}\n"));
    }

    @Test
    void guardShapePresentButPatternRejectsIsLeftUntouched() {
        // The guard shape is present, so the scan runs, but the pattern's
        // word boundary still rejects a longer identifier ending in main.
        String domain = "void domain(void) {\n}\n";
        assertEquals(domain, CompatShaderTransformer.normalizeMainVoidParameters(domain));
        // No closing parenthesis: the pattern cannot match.
        String unclosed = "void main(void {\n}\n";
        assertEquals(unclosed, CompatShaderTransformer.normalizeMainVoidParameters(unclosed));
        // void is only a prefix of the parameter name.
        String longer = "void main(voidx) {\n}\n";
        assertEquals(longer, CompatShaderTransformer.normalizeMainVoidParameters(longer));
    }
}
