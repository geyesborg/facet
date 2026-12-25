package org.soutalab.facet.forge.ui;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Contract for {@link FacetVideoSettingsScreen#tooltipLines}: the hovered
 * entry's description is capped at two wrapped lines, and the paragraph
 * scan keeps the old {@code split("\n")} rulings exactly - a carriage
 * return stays in its paragraph, empty paragraphs are skipped without
 * wrapping, and paragraphs past the cap are never wrapped at all (the
 * draw path runs per frame, so wrapping text that cannot show is the
 * allocation this seat removes).
 */
class FacetVideoSettingsScreenTooltipLinesContractTest {

    /** Records every paragraph handed to wrap; wraps to one line each. */
    private static final class RecordingWrap implements Function<String, List<String>> {
        final List<String> seen = new ArrayList<>();

        @Override
        public List<String> apply(String paragraph) {
            seen.add(paragraph);
            return List.of("[" + paragraph + "]");
        }
    }

    @Test
    void carriageReturnStaysInItsParagraph() {
        RecordingWrap wrap = new RecordingWrap();
        assertEquals(List.of("[a\r]", "[b]"),
                FacetVideoSettingsScreen.tooltipLines("a\r\nb", wrap));
        assertEquals(List.of("a\r", "b"), wrap.seen);
    }

    @Test
    void emptyParagraphsAreSkippedWithoutWrapping() {
        RecordingWrap wrap = new RecordingWrap();
        assertEquals(List.of("[a]", "[b]"),
                FacetVideoSettingsScreen.tooltipLines("\n\na\n\nb\n\n", wrap));
        assertEquals(List.of("a", "b"), wrap.seen);
        assertEquals(List.of(), FacetVideoSettingsScreen.tooltipLines("", new RecordingWrap()));
        assertEquals(List.of(), FacetVideoSettingsScreen.tooltipLines("\n\n", new RecordingWrap()));
    }

    @Test
    void whitespaceOnlyParagraphStillWraps() {
        RecordingWrap wrap = new RecordingWrap();
        assertEquals(List.of("[ ]", "[a]"),
                FacetVideoSettingsScreen.tooltipLines(" \na", wrap));
        assertEquals(List.of(" ", "a"), wrap.seen);
    }

    @Test
    void capStopsBeforeLaterParagraphsAreWrapped() {
        RecordingWrap wrap = new RecordingWrap();
        assertEquals(List.of("[a]", "[b]"),
                FacetVideoSettingsScreen.tooltipLines("a\nb\nc\nd", wrap));
        assertEquals(List.of("a", "b"), wrap.seen,
                "paragraphs past the two-line cap must not be wrapped");
    }

    @Test
    void multiLineWrapIsTruncatedAtTheCap() {
        List<String> seen = new ArrayList<>();
        Function<String, List<String>> wrap = paragraph -> {
            seen.add(paragraph);
            return List.of(paragraph + "1", paragraph + "2", paragraph + "3");
        };
        assertEquals(List.of("a1", "a2"),
                FacetVideoSettingsScreen.tooltipLines("a\nb", wrap));
        assertEquals(List.of("a"), seen);
    }

    @Test
    void wrapReturningNoLinesMovesToTheNextParagraph() {
        Function<String, List<String>> wrap =
                paragraph -> paragraph.equals("a") ? List.of() : List.of("[" + paragraph + "]");
        assertEquals(List.of("[b]", "[c]"),
                FacetVideoSettingsScreen.tooltipLines("a\nb\nc\nd", wrap));
    }
}
