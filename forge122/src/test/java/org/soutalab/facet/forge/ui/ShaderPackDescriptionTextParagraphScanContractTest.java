package org.soutalab.facet.forge.ui;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract for the description field's paragraph scan (perf seat 147 under
 * #1822): paragraphs end at each {@code \n}, a {@code \r} immediately
 * before that {@code \n} belongs to the separator, any other {@code \r}
 * stays in the paragraph, empty paragraphs are skipped without asking the
 * wrapper, a {@code null} wrap result is skipped, and the line cap stops
 * before later paragraphs are wrapped. These are the rulings the previous
 * {@code split("\r?\n")} implementation produced; the scan keeps them
 * without compiling the regex or allocating every paragraph on each draw.
 */
class ShaderPackDescriptionTextParagraphScanContractTest {

    /** Records every paragraph it is asked to wrap, returns it unwrapped. */
    private static final class RecordingWrap implements Function<String, List<String>> {
        final List<String> seen = new ArrayList<>();

        @Override
        public List<String> apply(String paragraph) {
            seen.add(paragraph);
            return List.of(paragraph);
        }
    }

    @Test
    void crlfSeparatesAndLoneOrDoubledCarriageReturnsStayInTheParagraph() {
        RecordingWrap wrap = new RecordingWrap();
        assertEquals(List.of("first", "second"),
                ShaderPackDescriptionText.descriptionLines("first\r\nsecond", wrap, 3));
        assertEquals(List.of("first", "second"), wrap.seen);

        // A '\r' with no '\n' after it is paragraph text, not a separator:
        // lone, trailing, and the first of a doubled pair before '\n'.
        assertEquals(List.of("a\rb"),
                ShaderPackDescriptionText.descriptionLines("a\rb", new RecordingWrap(), 3));
        assertEquals(List.of("a\r"),
                ShaderPackDescriptionText.descriptionLines("a\r", new RecordingWrap(), 3));
        assertEquals(List.of("a\r", "b"),
                ShaderPackDescriptionText.descriptionLines("a\r\r\nb", new RecordingWrap(), 3));
    }

    @Test
    void emptyParagraphsAreSkippedWithoutWrapping() {
        RecordingWrap wrap = new RecordingWrap();
        assertEquals(List.of("a", "b"),
                ShaderPackDescriptionText.descriptionLines("\n\na\n\r\n\nb\n", wrap, 5));
        assertEquals(List.of("a", "b"), wrap.seen);
        // A whitespace-only paragraph is not empty and still wraps.
        assertEquals(List.of("a", " ", "b"),
                ShaderPackDescriptionText.descriptionLines("a\n \nb", new RecordingWrap(), 5));
    }

    @Test
    void capStopsBeforeLaterParagraphsAreWrapped() {
        RecordingWrap wrap = new RecordingWrap();
        Function<String, List<String>> twoLines = paragraph -> {
            wrap.seen.add(paragraph);
            return List.of(paragraph + "1", paragraph + "2");
        };
        assertEquals(List.of("a1", "a2", "b1"),
                ShaderPackDescriptionText.descriptionLines("a\nb\nc\nd", twoLines, 3));
        assertEquals(List.of("a", "b"), wrap.seen);
    }

    @Test
    void nullWrapResultIsSkippedAndGuardsHold() {
        Function<String, List<String>> nullForB =
                paragraph -> paragraph.equals("b") ? null : List.of(paragraph);
        assertEquals(List.of("a", "c"),
                ShaderPackDescriptionText.descriptionLines("a\nb\nc", nullForB, 5));
        RecordingWrap wrap = new RecordingWrap();
        assertTrue(ShaderPackDescriptionText.descriptionLines("a\nb", wrap, 0).isEmpty());
        assertTrue(ShaderPackDescriptionText.descriptionLines("a\nb", wrap, -1).isEmpty());
        assertTrue(ShaderPackDescriptionText.descriptionLines("\r\n\r\n", wrap, 3).isEmpty());
        assertEquals(List.of(), wrap.seen);
    }
}
