package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * {@code parse(String)} scans the text in place by line bounds instead
 * of copying every physical line out of a reader, and presizes the
 * entry map. A text carrying a lone CR keeps the reader route, which
 * splits on it. Both routes rule identically: BOM, comments,
 * continuations, every separator spelling, escapes, duplicate order
 * and rarer break spellings as ordinary content.
 */
class McPatcherPropertiesIndexOfLinesContractTest {

    private static String filler(String separator, int lines) {
        StringBuilder builder = new StringBuilder();
        for (int i = 0; i < lines; i++) {
            builder.append("setting.").append(i)
                    .append("=value").append(i).append(separator);
        }
        return builder.toString();
    }

    @Test
    void largeLfAndCrlfTextsParseTheSame() {
        for (String separator : List.of("\n", "\r\n")) {
            McPatcherProperties properties = McPatcherProperties.parse(
                    filler(separator, 300)
                            + "method=ctm" + separator
                            + "tiles:0-10" + separator
                            + "connect block" + separator
                            + "#method=random" + separator
                            + "!tiles=99" + separator
                            + separator
                            + "method=overlay" + separator);
            assertEquals("value299", properties.get("setting.299"));
            assertEquals(List.of("ctm", "overlay"), properties.getAll("method"));
            assertEquals("overlay", properties.get("method"));
            assertEquals("0-10", properties.get("tiles"));
            assertEquals("block", properties.get("connect"));
        }
    }

    @Test
    void loneCrKeepsReaderSplitting() {
        McPatcherProperties properties = McPatcherProperties.parse(
                filler("\n", 50) + "method=ctm\rmethod=overlay\rtiles=0-10\r");
        assertEquals(List.of("ctm", "overlay"), properties.getAll("method"));
        assertEquals("0-10", properties.get("tiles"));
        // A lone CR at the very end is a break, not part of the value.
        assertEquals("ctm", McPatcherProperties.parse("method=ctm\r").get("method"));
    }

    @Test
    void bomContinuationAndEscapesAreUnchanged() {
        McPatcherProperties properties = McPatcherProperties.parse(
                "\uFEFFmethod=ctm\n"
                        + "tiles=0-\\\n 10\n"
                        + "a\\=b=c\\:d\n"
                        + "key=value\\ \n"
                        + "even=1\\\\\n"
                        + "next=2\n");
        assertEquals("ctm", properties.get("method"));
        assertEquals("0-10", properties.get("tiles"));
        assertEquals("c:d", properties.get("a=b"));
        assertEquals("value ", properties.get("key"));
        assertEquals("1\\", properties.get("even"));
        assertEquals("2", properties.get("next"));
    }

    @Test
    void rarerBreakSpellingsStayContentAndSmallTextsParse() {
        McPatcherProperties properties = McPatcherProperties.parse(
                "method=ctm\nnote=a\u000bb\u000cc\u0085d\u2028e\u2029f\n");
        assertEquals("a\u000bb\u000cc\u0085d\u2028e\u2029f", properties.get("note"));
        assertEquals("ctm", McPatcherProperties.parse("method=ctm").get("method"));
        assertNull(McPatcherProperties.parse("").get("method"));
        assertNull(McPatcherProperties.parse("\n\n# only comments\n").get("method"));
        assertEquals("ctm", McPatcherProperties.parse("\uFEFFmethod=ctm").get("method"));
    }
}
