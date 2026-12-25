package org.soutalab.facet.shader.shaderpack.preprocessor;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.shaderpack.StringPair;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code PropertiesPreprocessor.cleanLines} runs over every line of
 * every pack properties file at load. It used to materialise the raw
 * line with one substring and its ASCII-trimmed form with a second,
 * including for blank lines that are then dropped. The trim now runs
 * on bounds in the source: a kept line is materialised once and a
 * blank line not at all. The reading is unchanged - ASCII space/tab
 * pads trim, control and Unicode pads stay attached, every
 * {@code \R} separator breaks a line, directive and comment lines
 * keep their existing ruling, and a mid-line {@code #} still swaps
 * to the passthrough marker.
 */
class PropertiesPreprocessorCleanLinesTrimScanContractTest {

    @Test
    void canonicalAndPaddedLinesTrimOnBounds() {
        assertEquals("key=val\n", PropertiesPreprocessor.cleanLines("key=val\n"));
        assertEquals("key=val\nother=x\n",
                PropertiesPreprocessor.cleanLines("  key=val \t\n\tother=x\n"));
        assertEquals("key = spaced value\n",
                PropertiesPreprocessor.cleanLines(" key = spaced value \n"));
        assertEquals("#define FOO 1\n",
                PropertiesPreprocessor.cleanLines("  #define FOO 1 \t\n"));
        assertEquals("# define FOO 1\n",
                PropertiesPreprocessor.cleanLines("\t# define FOO 1\n"));
    }

    @Test
    void blankAndWhitespaceOnlyLinesDrop() {
        assertEquals("\n", PropertiesPreprocessor.cleanLines(""));
        assertEquals("\n", PropertiesPreprocessor.cleanLines("   "));
        assertEquals("key=val\n",
                PropertiesPreprocessor.cleanLines("\n  \n\t\nkey=val\n\n"));
        assertEquals("key=val\n",
                PropertiesPreprocessor.cleanLines("\r\n \r\nkey=val\r\n"));
    }

    @Test
    void controlAndUnicodePadsStayAttached() {
        assertEquals("\u001ckey=val\n",
                PropertiesPreprocessor.cleanLines("\u001ckey=val\n"));
        assertEquals("key=val\u2003\n",
                PropertiesPreprocessor.cleanLines("key=val\u2003\n"));
        assertEquals("\u2003\nkey=val\n",
                PropertiesPreprocessor.cleanLines(" \u2003 \nkey=val\n"));
        assertEquals("\u00a0key=val\n",
                PropertiesPreprocessor.cleanLines("\u00a0key=val\n"));
    }

    @Test
    void everyLineSeparatorBreaksTheSame() {
        assertEquals("a=1\nb=2\nc=3\nd=4\ne=5\nf=6\ng=7\nh=8\n",
                PropertiesPreprocessor.cleanLines(
                        "a=1\r\nb=2\rc=3\u000bd=4\fe=5\u0085f=6\u2028g=7\u2029h=8"));
        assertEquals("a=1\nb=2\n",
                PropertiesPreprocessor.cleanLines(" a=1 \r\n b=2 "));
    }

    @Test
    void directiveCommentAndHashRulingsAreUnchanged() {
        assertEquals("#define FOO 1\n\nkey=val\n",
                PropertiesPreprocessor.cleanLines("#define FOO 1\n# comment\nkey=val\n"));
        assertEquals("path=aIRIS_PASSTHROUGHHASHb\n",
                PropertiesPreprocessor.cleanLines("path=a#b\n"));
    }

    @Test
    void paddedDefineStillDefinesThroughPreprocess() {
        String result = PropertiesPreprocessor.preprocessSource(
                "  #define FOO 1 \t\n#ifdef FOO\nkey=on\n#else\nkey=off\n#endif\n",
                List.<StringPair>of());
        assertTrue(result.contains("key=on"), result);
        assertFalse(result.contains("key=off"), result);
    }
}
