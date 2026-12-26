package org.soutalab.facet.shader.shaderpack.parsing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * {@code takeWord} copied the whole remaining line with
 * {@code toCharArray()} before scanning its leading word, though only
 * that word is read. The in-place scan must land the same word, leave
 * the same rest, and refuse the same non-word starts.
 */
class ParsedStringTakeWordInPlaceScanContractTest {

    @Test
    void leadingWordIsTakenAndRestIsKept() {
        ParsedString line = new ParsedString("BLOOM // a long trailing comment with words");
        assertEquals("BLOOM", line.takeWord());
        assertEquals(" // a long trailing comment with words", line.takeRest());

        ParsedString whole = new ParsedString("shadowMapResolution");
        assertEquals("shadowMapResolution", whole.takeWord());
        assertTrue(whole.isEnd());

        ParsedString mixed = new ParsedString("_colortex0Format=RGBA16");
        assertEquals("_colortex0Format", mixed.takeWord());
        assertEquals("=RGBA16", mixed.takeRest());
    }

    @Test
    void nonWordStartsStillRefuse() {
        assertNull(new ParsedString("").takeWord());
        assertNull(new ParsedString(" BLOOM").takeWord());
        assertNull(new ParsedString(".5").takeWord());
        assertNull(new ParsedString("#define").takeWord());
        // Unicode letters/digits are not ASCII word characters.
        assertNull(new ParsedString("\uff22LOOM").takeWord());
        assertNull(new ParsedString("\uff11abc").takeWord());
    }

    @Test
    void wordStopsAtFirstNonWordCharacter() {
        ParsedString glued = new ParsedString("BLOOM\uff22");
        assertEquals("BLOOM", glued.takeWord());
        assertEquals("\uff22", glued.takeRest());

        ParsedString second = new ParsedString("first second");
        assertEquals("first", second.takeWord());
        assertTrue(second.takeSomeWhitespace());
        assertEquals("second", second.takeWord());
        assertTrue(second.isEnd());
    }
}
