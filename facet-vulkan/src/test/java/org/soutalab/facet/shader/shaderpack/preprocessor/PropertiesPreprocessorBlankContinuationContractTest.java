package org.soutalab.facet.shader.shaderpack.preprocessor;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.StringReader;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * {@code cleanLines} dropped every blank line, including the one after a
 * line continuation. With the blank gone the continuation joined the next
 * line into the value, so {@code block.101 = minecraft:stone \}, a blank
 * line and {@code block.102 = minecraft:dirt} parsed as one entry and
 * {@code block.102} never existed. IdMap's blank-continuation collapse
 * already rules this case on processed text (a blank run before the next
 * {@code key=} ends the continuation there, a blank run before branch
 * text keeps the branch in the value), but it never saw the blank because
 * it was dropped here first. The blank now survives exactly where that
 * ruling ends the continuation - before a key-like line or a directive -
 * and still drops before branch text.
 */
class PropertiesPreprocessorBlankContinuationContractTest {

    @Test
    void blankBeforeNextKeyIsPreservedSoTheKeySurvives() throws IOException {
        String cleaned = PropertiesPreprocessor.cleanLines(
                "block.101 = minecraft:stone \\\n\nblock.102 = minecraft:dirt\n");
        assertEquals("block.101 = minecraft:stone \\\n\nblock.102 = minecraft:dirt\n", cleaned);

        Properties properties = new Properties();
        properties.load(new StringReader(cleaned));
        assertEquals("minecraft:stone", properties.getProperty("block.101").strip());
        assertEquals("minecraft:dirt", properties.getProperty("block.102").strip(),
                "the key after the blank is its own entry, not part of the value above");

        assertEquals("a = x \\\n\nblock.100-x_y   = stone\n",
                PropertiesPreprocessor.cleanLines("a = x \\\n  \n\t\n  block.100-x_y   = stone\n"),
                "a blank run collapses to the one preserved blank (lines are trimmed as before)");
    }

    @Test
    void blankBeforeBranchTextStillDrops() {
        assertEquals("block.100 = minecraft:fern \\\nminecraft:short_grass\nblock.101 = minecraft:stone\n",
                PropertiesPreprocessor.cleanLines(
                        "block.100 = minecraft:fern \\\n\nminecraft:short_grass\nblock.101 = minecraft:stone\n"),
                "branch text (the colon breaks the key shape) stays in the continued value");
        assertEquals("a = x \\\nbranch\n",
                PropertiesPreprocessor.cleanLines("a = x \\\n\nbranch\n"));
    }

    @Test
    void escapedBackslashesAndPlainBlanksStillDrop() {
        assertEquals("a = x\\\\\nb = y\n",
                PropertiesPreprocessor.cleanLines("a = x\\\\\n\nb = y\n"),
                "an even backslash run is escaped backslashes, not a continuation");
        assertEquals("a = x\nb = y\n",
                PropertiesPreprocessor.cleanLines("a = x\n\n\nb = y\n"),
                "blanks with no continuation before them drop as before");
        assertEquals("a = x \\\n",
                PropertiesPreprocessor.cleanLines("a = x \\\n\n"),
                "a blank run at end of file still drops");
    }

    @Test
    void blankBeforeDirectiveIsPreservedAndCommentEmitsItsOwn() {
        assertEquals("a = x \\\n\n#ifdef FOO\nb = y\n#endif\n",
                PropertiesPreprocessor.cleanLines("a = x \\\n\n#ifdef FOO\nb = y\n#endif\n"),
                "the value ends before the directive instead of swallowing its output");
        assertEquals("a = x \\\n\nb = y\n",
                PropertiesPreprocessor.cleanLines("a = x \\\n\n# just a comment\nb = y\n"),
                "a comment line already emits the blank that ends the value, no second one");
    }

    @Test
    void crlfBlankBeforeNextKeyIsPreserved() {
        assertEquals("a = x \\\n\nb = y\n",
                PropertiesPreprocessor.cleanLines("a = x \\\r\n\r\nb = y\r\n"));
        assertEquals("a = x\nb = y\n",
                PropertiesPreprocessor.cleanLines("a = x\r\n\r\nb = y\r\n"));
    }
}
