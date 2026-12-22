package org.soutalab.facet.shader.shaderpack.option;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Option discovery trims each line before parsing it, trims the
 * trailing-comment rest of an "#ifdef" line, and trims before the
 * leading-comment check. Those trims used String.trim, which also
 * strips the FS-GS-RS-US controls and every other control at or
 * below space. GLSL whitespace is ASCII, so "<FS>#define BLOOM",
 * "#define BLOOM<US>" and "#ifdef BLOOM <FS>// toggle" landed as
 * genuine options/references no shader line can write (em-space and
 * ideographic padding already refused, since trim does not strip
 * them). These pins run the control-padded forms through
 * OptionAnnotatedSource; canonical indented, glued and commented
 * forms are unchanged.
 */
class UnicodeWhitespaceOptionLineTrimContractTest {

    @Test
    void controlPaddedHeadsAndTailsAreNotOptionsOrReferences() {
        OptionAnnotatedSource source = new OptionAnnotatedSource(
                "\u001c#define BLOOM\n"
                        + "\u0001#ifdef BLOOM\n"
                        + "\u001d//#define FOG\n"
                        + "#define HAZE\u001f\n"
                        + "#ifdef HAZE\u001e\n");
        assertEquals(0, source.getBooleanOptions().size());
        assertTrue(source.getBooleanDefineReferences().isEmpty());
    }

    @Test
    void controlPaddedTrailingCommentsAreNotReferences() {
        OptionAnnotatedSource source = new OptionAnnotatedSource(
                "#ifdef BLOOM \u001c// toggle\n"
                        + "#ifdef FOG /*x*/\u001d\n"
                        + "#ifdef HAZE \u001c/*x*/\n");
        assertTrue(source.getBooleanDefineReferences().isEmpty());
    }

    @Test
    void canonicalIndentedAndCommentedFormsUnchanged() {
        OptionAnnotatedSource source = new OptionAnnotatedSource(
                "  #define BLOOM\n"
                        + "\t#ifdef BLOOM\n"
                        + "\u000b#define FOG\n"
                        + "\f#ifdef FOG\n"
                        + "#define HAZE  \n"
                        + "//#define MIST\n"
                        + "  //#define DEW\n"
                        + "#ifdef HAZE // toggle\n"
                        + "#ifdef MIST /*x*/\n");
        assertEquals(5, source.getBooleanOptions().size());
        assertTrue(source.getBooleanDefineReferences().containsKey("BLOOM"));
        assertTrue(source.getBooleanDefineReferences().containsKey("FOG"));
        assertTrue(source.getBooleanDefineReferences().containsKey("HAZE"));
        assertTrue(source.getBooleanDefineReferences().containsKey("MIST"));
    }
}
