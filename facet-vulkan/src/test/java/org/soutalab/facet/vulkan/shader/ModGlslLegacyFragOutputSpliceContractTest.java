package org.soutalab.facet.vulkan.shader;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * Contract for the legacy fragment-output lowering in
 * {@link ModGlslTranslator#lowerLegacyFragOutputs}: {@code gl_FragColor}
 * and {@code gl_FragData[n]} lower to the declared {@code facet_} outputs
 * in one candidate pass over the {@code gl_Frag} occurrences, exactly as
 * the three regex passes ruled, instead of three whole-source regex scans
 * and their intermediate copies on every fragment stage.
 */
class ModGlslLegacyFragOutputSpliceContractTest {

    @Test
    void lowersColorAndEveryIndexSpelling() {
        assertEquals("facet_FragColor = vec4(1.0);",
                ModGlslTranslator.lowerLegacyFragOutputs("gl_FragColor = vec4(1.0);"));
        assertEquals("facet_FragColor = a; facet_FragData1 = b; facet_FragData2 = c;",
                ModGlslTranslator.lowerLegacyFragOutputs(
                        "gl_FragData[00] = a; gl_FragData[01] = b; gl_FragData[0x2] = c;"));
        assertEquals("facet_FragData3 = a; facet_FragData7 = b;",
                ModGlslTranslator.lowerLegacyFragOutputs(
                        "gl_FragData[3u] = a; gl_FragData [ 7 ] = b;"));
        assertEquals("facet_FragData1 = a;",
                ModGlslTranslator.lowerLegacyFragOutputs("gl_FragData\t[\n1\r] = a;"));
        assertEquals("facet_FragColor facet_FragData1",
                ModGlslTranslator.lowerLegacyFragOutputs("gl_FragData[0] gl_FragData[1]"));
    }

    @Test
    void longerIdentifiersAndDynamicIndicesStayVerbatim() {
        String source = "gl_FragColorExtra = a; xgl_FragColor = b; gl_FragData[i] = c;"
                + " gl_FragDataX[1] = d; mygl_FragData[1] = e;";
        assertSame(source, ModGlslTranslator.lowerLegacyFragOutputs(source));
        String modern = "void main() { outColor = vec4(1.0); }";
        assertSame(modern, ModGlslTranslator.lowerLegacyFragOutputs(modern));
    }

    @Test
    void gluedInvalidIndexStaysVerbatimInsteadOfThrowing() {
        // The flank ruling comes before the index parse, as the patterns'
        // word boundary did: a glued candidate never reached the parse.
        String glued = "xgl_FragData[08] = a;";
        assertSame(glued, ModGlslTranslator.lowerLegacyFragOutputs(glued));
        IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
                () -> ModGlslTranslator.lowerLegacyFragOutputs("gl_FragData[08] = a;"));
        assertTrue(refused.getMessage().contains("gl_FragData[08]"), refused.getMessage());
        assertThrows(IllegalArgumentException.class,
                () -> ModGlslTranslator.lowerLegacyFragOutputs("gl_FragData[9999999999] = a;"));
    }

    @Test
    void exactZeroReplacementGluesTheNextDataCandidate() {
        // The exact-zero pass ran first and its facet_FragColor ends in a
        // word character, so a data candidate glued directly behind it
        // never matched the later pass; an exact-zero neighbour was
        // already replaced by that first pass, and a colour neighbour was
        // replaced by the pass before it.
        assertEquals("facet_FragColorgl_FragData[00]",
                ModGlslTranslator.lowerLegacyFragOutputs("gl_FragData[0]gl_FragData[00]"));
        assertEquals("facet_FragColorgl_FragData[08]",
                ModGlslTranslator.lowerLegacyFragOutputs("gl_FragData[0]gl_FragData[08]"));
        assertEquals("facet_FragColorfacet_FragColor",
                ModGlslTranslator.lowerLegacyFragOutputs("gl_FragData[0]gl_FragData[0]"));
        assertEquals("facet_FragColorfacet_FragColor",
                ModGlslTranslator.lowerLegacyFragOutputs("gl_FragData[0]gl_FragColor"));
        assertEquals("facet_FragData1facet_FragData2",
                ModGlslTranslator.lowerLegacyFragOutputs("gl_FragData[1]gl_FragData[2]"));
    }

    @Test
    void nestedCandidatesLowerInsideOut() {
        assertEquals("gl_FragData[facet_FragColor]",
                ModGlslTranslator.lowerLegacyFragOutputs("gl_FragData[gl_FragColor]"));
        assertEquals("gl_FragData[facet_FragColor]",
                ModGlslTranslator.lowerLegacyFragOutputs("gl_FragData[gl_FragData[0]]"));
    }

    @Test
    void nonAsciiFlanksKeepThePatternRuling() {
        // A combining mark before the name is a word flank for the
        // patterns, a plain accented letter is not; both keep the
        // original patterns' ruling through the fallback.
        assertEquals("9\u0301gl_FragColor",
                ModGlslTranslator.lowerLegacyFragOutputs("9\u0301gl_FragColor"));
        assertEquals("\u00e9facet_FragColor",
                ModGlslTranslator.lowerLegacyFragOutputs("\u00e9gl_FragColor"));
        assertEquals("facet_FragColor\u00e9",
                ModGlslTranslator.lowerLegacyFragOutputs("gl_FragColor\u00e9"));
    }
}
