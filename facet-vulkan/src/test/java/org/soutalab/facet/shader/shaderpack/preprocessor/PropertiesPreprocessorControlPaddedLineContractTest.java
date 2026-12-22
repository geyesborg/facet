package org.soutalab.facet.shader.shaderpack.preprocessor;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.shaderpack.StringPair;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Properties/preprocessor whitespace is ASCII, but
 * {@code PropertiesPreprocessor.cleanLines} trimmed every line with
 * {@code String.trim}, which also strips every control at or below
 * space. A control-padded directive line therefore landed as
 * canonical - {@code \u001c#define FOO} defined the macro and
 * {@code \u001c#ifdef FOO} opened the branch - even though an
 * em-space pad already missed and stayed property text. Lines now
 * trim ASCII whitespace only, so a control pad stays attached and
 * the line degrades like any other garbled line. Canonical,
 * indented, ASCII-padded, spaced-directive, comment, property and
 * blank forms are unchanged.
 */
class PropertiesPreprocessorControlPaddedLineContractTest {

    private static String preprocess(String source) {
        return PropertiesPreprocessor.preprocessSource(source, List.<StringPair>of());
    }

    @Test
    void controlPaddedDefineDoesNotDefineTheMacro() {
        String result = preprocess("\u001c#define FOO 1\n#ifdef FOO\nkey=on\n#else\nkey=off\n#endif\n");
        assertTrue(result.contains("key=off"), result);
        assertFalse(result.contains("key=on"), result);
        String gs = preprocess("\u001d#define FOO 1\n#ifdef FOO\nkey=on\n#else\nkey=off\n#endif\n");
        assertTrue(gs.contains("key=off"), gs);
        assertFalse(gs.contains("key=on"), gs);
    }

    @Test
    void emSpacePaddedDefineStillDoesNotDefineTheMacro() {
        String result = preprocess("\u2003#define FOO 1\n#ifdef FOO\nkey=on\n#else\nkey=off\n#endif\n");
        assertTrue(result.contains("key=off"), result);
        assertFalse(result.contains("key=on"), result);
    }

    @Test
    void canonicalIndentedAndAsciiPaddedDefinesStillDefine() {
        for (String head : new String[] {"#define FOO 1", "  #define FOO 1", "\t#define FOO 1 \t", "# define FOO 1"}) {
            String result = preprocess(head + "\n#ifdef FOO\nkey=on\n#else\nkey=off\n#endif\n");
            assertTrue(result.contains("key=on"), head + " -> " + result);
            assertFalse(result.contains("key=off"), head + " -> " + result);
        }
    }

    @Test
    void controlPadsStayAttachedToPropertyAndBlankLines() {
        assertEquals("key=val\u001c\n", PropertiesPreprocessor.cleanLines("key=val\u001c\n"));
        assertEquals("key=val\u2003\n", PropertiesPreprocessor.cleanLines("key=val\u2003\n"));
        assertEquals("key=val\n", PropertiesPreprocessor.cleanLines(" key=val \n"));
        assertEquals("\u001c\nkey=val\n", PropertiesPreprocessor.cleanLines("\u001c\nkey=val\n"));
        assertEquals("\u2003\nkey=val\n", PropertiesPreprocessor.cleanLines("\u2003\nkey=val\n"));
        assertEquals("key=val\n", PropertiesPreprocessor.cleanLines("\n\nkey=val\n"));
    }
}
