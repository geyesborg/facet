package org.soutalab.facet.forge.ui;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * The pack config screen's description and value-label text seats (#4055),
 * extracted device-free so the resolution rules are contract-tested without
 * a live GuiScreen.
 *
 * <p>Packs document their options in two places Facet already parses: the
 * lang file's {@code option.<id>.comment} / {@code profile.<name>.comment} /
 * {@code screen.<id>.comment} entries, and the source trailing comment kept
 * on the option ({@code BaseOption.getComment()}). The lang entry wins; the
 * source comment is the fallback; neither means no description. String
 * option values likewise render through the pack's
 * {@code value.<OPTION>.<value>} label when one exists, with the raw token
 * as the fallback (slider numbers have no label and stay numeric).
 */
final class ShaderPackDescriptionText {

    /** The active pack's text for {@code key}, or {@code fallback} when absent. */
    @FunctionalInterface
    interface PackText {
        String text(String key, String fallback);
    }

    private ShaderPackDescriptionText() {
    }

    static String optionDescription(PackText packText, String optionId, String sourceComment) {
        return description(packText, "option." + optionId + ".comment", sourceComment);
    }

    /** The current profile's description; {@code null} (Custom) has none. */
    static String profileDescription(PackText packText, String profileName) {
        if (profileName == null) {
            return "";
        }
        return description(packText, "profile." + profileName + ".comment", null);
    }

    static String screenDescription(PackText packText, String screenId) {
        return description(packText, "screen." + screenId + ".comment", null);
    }

    private static String description(PackText packText, String key, String sourceComment) {
        String fallback = sourceComment == null || sourceComment.isBlank() ? "" : sourceComment;
        String text = packText.text(key, fallback);
        // A blank lang entry must not blank the field over a real source
        // comment; ShaderPackRuntime.translate already filters blanks, this
        // keeps the seat correct for any lookup.
        return text == null || text.isBlank() ? fallback : text;
    }

    static String valueLabel(PackText packText, String optionId, String currentValue) {
        if (currentValue == null || currentValue.isEmpty()) {
            return currentValue == null ? "" : currentValue;
        }
        String label = packText.text("value." + optionId + "." + currentValue, currentValue);
        return label == null || label.isBlank() ? currentValue : label;
    }

    /**
     * The lines the fixed description field shows: paragraphs split on
     * {@code \n} (empty ones skipped, mirroring the video settings field),
     * each wrapped by {@code wrap}, capped at {@code maxLines} so long pack
     * text can never run past the field or over the footer.
     */
    static List<String> descriptionLines(String text, Function<String, List<String>> wrap,
                                         int maxLines) {
        List<String> lines = new ArrayList<>();
        if (text == null || text.isBlank() || maxLines <= 0) {
            return lines;
        }
        for (String paragraph : text.split("\r?\n")) {
            if (paragraph.isEmpty()) {
                continue;
            }
            List<String> wrapped = wrap.apply(paragraph);
            if (wrapped == null) {
                continue;
            }
            for (String line : wrapped) {
                if (lines.size() >= maxLines) {
                    return lines;
                }
                lines.add(line);
            }
        }
        return lines;
    }
}
