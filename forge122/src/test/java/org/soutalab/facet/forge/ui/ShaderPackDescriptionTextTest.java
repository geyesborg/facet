package org.soutalab.facet.forge.ui;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract for the pack config screen's description/value-label text seats
 * (#4055): the pack's {@code .comment} lang text wins over the source
 * trailing comment, a missing or blank lang entry falls back instead of
 * blanking the field, string values render through their
 * {@code value.<OPTION>.<value>} label with the raw token as fallback, and
 * long descriptions wrap and cap to the fixed field's line count.
 *
 * <p>The lookup fake mirrors {@code ShaderPackRuntime.translate}: a present
 * non-blank lang entry is returned, anything else returns the fallback.
 */
class ShaderPackDescriptionTextTest {

    private static ShaderPackDescriptionText.PackText packText(Map<String, String> lang) {
        return (key, fallback) -> {
            String text = lang.get(key);
            return text == null || text.isBlank() ? fallback : text;
        };
    }

    @Test
    void optionDescriptionPrefersLangCommentOverSourceComment() {
        var pack = packText(Map.of("option.SHADOW_QUALITY.comment", "Higher is sharper."));
        assertEquals("Higher is sharper.", ShaderPackDescriptionText.optionDescription(
                pack, "SHADOW_QUALITY", "source trailing comment"));
    }

    @Test
    void optionDescriptionFallsBackToSourceCommentWhenLangKeyMissing() {
        var pack = packText(Map.of());
        assertEquals("source trailing comment", ShaderPackDescriptionText.optionDescription(
                pack, "SHADOW_QUALITY", "source trailing comment"));
    }

    @Test
    void optionDescriptionIsEmptyWhenNeitherLangNorSourceHasText() {
        var pack = packText(Map.of());
        assertEquals("", ShaderPackDescriptionText.optionDescription(pack, "X", null));
        assertEquals("", ShaderPackDescriptionText.optionDescription(pack, "X", ""));
        assertEquals("", ShaderPackDescriptionText.optionDescription(pack, "X", "   "));
    }

    @Test
    void blankLangCommentDoesNotBlankTheSourceFallback() {
        // Even a lookup that hands back the blank entry verbatim must not
        // blank the field over a real source comment.
        ShaderPackDescriptionText.PackText blankLang = (key, fallback) -> "  ";
        assertEquals("source trailing comment", ShaderPackDescriptionText.optionDescription(
                blankLang, "X", "source trailing comment"));
    }

    @Test
    void profileAndScreenDescriptionsUseTheirCommentKeys() {
        var pack = packText(Map.of(
                "profile.High.comment", "The expensive one.",
                "screen.shadow.comment", "Shadow settings."));
        assertEquals("The expensive one.",
                ShaderPackDescriptionText.profileDescription(pack, "High"));
        assertEquals("Shadow settings.",
                ShaderPackDescriptionText.screenDescription(pack, "shadow"));
        // No current profile (Custom) and a screen without a comment both
        // resolve to no description, so the field shows its hint.
        assertEquals("", ShaderPackDescriptionText.profileDescription(pack, null));
        assertEquals("", ShaderPackDescriptionText.screenDescription(pack, "water"));
    }

    @Test
    void valueLabelUsesPackLabelWithRawTokenFallback() {
        var pack = packText(Map.of("value.RENDER_MODE.2", "Deferred"));
        assertEquals("Deferred", ShaderPackDescriptionText.valueLabel(pack, "RENDER_MODE", "2"));
        // Slider numbers and unlabelled tokens keep showing the raw value.
        assertEquals("1.25", ShaderPackDescriptionText.valueLabel(pack, "EXPOSURE", "1.25"));
        assertEquals("", ShaderPackDescriptionText.valueLabel(pack, "EXPOSURE", ""));
        assertEquals("", ShaderPackDescriptionText.valueLabel(pack, "EXPOSURE", null));
    }

    @Test
    void descriptionLinesWrapParagraphsAndCapToTheField() {
        // A width-10 fake wrapper: the production paragraph split, empty
        // paragraph skip, and line cap are what is under test.
        java.util.function.Function<String, List<String>> wrap = text -> {
            List<String> lines = new ArrayList<>();
            for (int i = 0; i < text.length(); i += 10) {
                lines.add(text.substring(i, Math.min(text.length(), i + 10)));
            }
            return lines;
        };
        assertEquals(List.of("0123456789", "abc"),
                ShaderPackDescriptionText.descriptionLines("0123456789abc", wrap, 3));
        assertEquals(List.of("first", "second"),
                ShaderPackDescriptionText.descriptionLines("first\n\nsecond", wrap, 3));
        assertEquals(List.of("first", "second"),
                ShaderPackDescriptionText.descriptionLines("first\r\nsecond", wrap, 3));
        List<String> capped = ShaderPackDescriptionText.descriptionLines(
                "0123456789".repeat(6), wrap, 3);
        assertEquals(3, capped.size());
        assertTrue(ShaderPackDescriptionText.descriptionLines("", wrap, 3).isEmpty());
        assertTrue(ShaderPackDescriptionText.descriptionLines(null, wrap, 3).isEmpty());
        assertTrue(ShaderPackDescriptionText.descriptionLines("   ", wrap, 3).isEmpty());
    }
}
