package org.soutalab.facet.shader.shaderpack.option;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;

/**
 * The comment text outside an option's allowed-values bracket is pack
 * text, and shaderpack whitespace is ASCII: {@code String.trim} also
 * strips the FS-GS-RS-US controls and every other control at or below
 * space, so a control-padded comment landed as the canonical
 * description even though the bracket split and the slider-token guard
 * in the same file leave such a pad in place (an em-space pad already
 * stayed).
 */
class StringOptionCommentControlPadContractTest {

    private static Optional<String> comment(String comment) {
        return StringOption.create(OptionType.DEFINE, "QUALITY", comment, "LOW")
                .getComment();
    }

    @Test
    void controlPaddedCommentKeepsItsPad() {
        assertEquals(Optional.of("\u001CQuality"), comment("\u001CQuality [LOW HIGH]"));
        assertEquals(Optional.of("Quality \u001F"), comment("Quality [LOW HIGH]\u001F"),
                "the space before the bracket stays too: the control pad is the edge");
        assertEquals(Optional.of("\u0001Quality"), comment("\u0001Quality [LOW HIGH]"));
        assertEquals(Optional.of("\u001C"), comment("\u001C[LOW HIGH]"),
                "a control-only comment is literal text, not an empty description");
        assertEquals(List.of("LOW", "HIGH"),
                StringOption.create(OptionType.DEFINE, "QUALITY",
                        "\u001CQuality [LOW HIGH]", "LOW").getAllowedValues(),
                "the bracket values beside the pad are unchanged");
    }

    @Test
    void asciiAndCanonicalCommentsAreUnchanged() {
        assertEquals(Optional.of("Quality"), comment("Quality [LOW HIGH]"));
        assertEquals(Optional.of("Quality"), comment("  Quality [LOW HIGH]  "));
        assertEquals(Optional.of("Quality"), comment("\tQuality [LOW HIGH]\u000B\f"));
        assertEquals(Optional.of("\u2003Quality"), comment("\u2003Quality [LOW HIGH]"),
                "an em-space pad already stayed and still does");
        assertTrue(comment(" [LOW HIGH]").isEmpty(),
                "an ASCII-blank comment is still no description");
        assertTrue(comment("[LOW HIGH]").isEmpty());
    }
}
