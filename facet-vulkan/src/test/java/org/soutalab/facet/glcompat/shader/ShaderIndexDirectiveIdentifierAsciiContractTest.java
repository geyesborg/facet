package org.soutalab.facet.glcompat.shader;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * GLSL identifiers write ASCII letters, digits and underscores. A directive
 * reference with a Unicode letter or decimal digit glued to the name was
 * collected whole by {@code Character.isLetter/isLetterOrDigit}, so it never
 * matched the ASCII prototype it references and the rename guard in
 * {@code GlslVulkanPreprocess} renamed the function while the macro body
 * still called the old name. The same reference ending at ASCII punctuation
 * already blocked the rename.
 */
class ShaderIndexDirectiveIdentifierAsciiContractTest {

    private static Set<String> collect(String text) {
        Set<String> out = new HashSet<>();
        ShaderIndex.collectIdentifiers(text, out);
        return out;
    }

    @Test
    void unicodeGluedReferenceStillNamesTheAsciiIdentifier() {
        assertEquals(Set.of("myFunc"), collect("myFunc\u00e9"));
        assertEquals(Set.of("myFunc"), collect("myFunc\u0662"));
        assertEquals(Set.of("myFunc"), collect("myFunc\uff12"));
        assertEquals(Set.of("myFunc"), collect("\u00e9myFunc"));
        assertEquals(Set.of("my", "unc"), collect("my\u017func"));
        assertEquals(Set.of("caf"), collect("caf\u00e9"));
    }

    @Test
    void asciiIdentifiersAreUnchanged() {
        assertEquals(Set.of("myFunc"), collect("myFunc;"));
        assertEquals(Set.of("myFunc"), collect("myFunc()"));
        assertEquals(Set.of("_myFunc2", "x"), collect("_myFunc2 x"));
        assertEquals(Set.of("myFunc"), collect("2myFunc"));
        assertEquals(Set.of("a", "b_c", "D9"), collect("a b_c D9"));
        assertEquals(Set.of(), collect(""));
        assertEquals(Set.of(), collect(null));
    }
}
