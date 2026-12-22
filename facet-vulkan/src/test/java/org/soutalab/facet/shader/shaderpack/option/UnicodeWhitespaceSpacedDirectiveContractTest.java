package org.soutalab.facet.shader.shaderpack.option;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Spaced directive heads ("# define BLOOM") collapse to the glued
 * spelling for option discovery, but the collapse skipped
 * Character.isWhitespace between "//" and "#", between "#" and the
 * directive name, and accepted it as the boundary after the name.
 * GLSL whitespace is ASCII, so "#<em-space>define BLOOM",
 * "#<ideographic-space>ifdef BLOOM", "//<FS># define FOG" and
 * "# define<FS>BLOOM" landed as genuine options/references no
 * shader line can write. These pins run the Unicode/control forms
 * through OptionAnnotatedSource; canonical spaced and glued forms
 * are unchanged.
 */
class UnicodeWhitespaceSpacedDirectiveContractTest {

    @Test
    void unicodeSpacedHeadsAreNotOptionsOrReferences() {
        OptionAnnotatedSource source = new OptionAnnotatedSource(
                "#\u2003define BLOOM\n"
                        + "#\u3000ifdef BLOOM\n"
                        + "#\u2028ifndef BLOOM\n"
                        + "#\u001cdefine FOG\n"
                        + "#\u001fdefine HAZE\n");
        assertEquals(0, source.getBooleanOptions().size());
        assertTrue(source.getBooleanDefineReferences().isEmpty());
    }

    @Test
    void controlCommentAndBoundaryFormsAreNotOptions() {
        OptionAnnotatedSource source = new OptionAnnotatedSource(
                "//\u001c# define FOG\n"
                        + "# define\u001cBLOOM\n"
                        + "# ifdef\u001dBLOOM\n");
        assertEquals(0, source.getBooleanOptions().size());
        assertTrue(source.getBooleanDefineReferences().isEmpty());
    }

    @Test
    void canonicalSpacedAndGluedFormsUnchanged() {
        OptionAnnotatedSource source = new OptionAnnotatedSource(
                "# define BLOOM\n"
                        + "#\tifdef BLOOM\n"
                        + "#\tdefine FOG\n"
                        + "# ifdef FOG\n"
                        + "#define HAZE\n"
                        + "#ifdef HAZE\n"
                        + "// # define MIST\n"
                        + "//#define DEW\n");
        assertEquals(5, source.getBooleanOptions().size());
        assertTrue(source.getBooleanDefineReferences().containsKey("BLOOM"));
        assertTrue(source.getBooleanDefineReferences().containsKey("FOG"));
        assertTrue(source.getBooleanDefineReferences().containsKey("HAZE"));
        assertFalse(source.getBooleanDefineReferences().containsKey("MIST"));
    }
}
