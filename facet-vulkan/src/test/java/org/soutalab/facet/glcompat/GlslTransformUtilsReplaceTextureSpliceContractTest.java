package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import org.junit.jupiter.api.Test;

/**
 * {@code replaceTexture} ran a contains guard and then a full-source
 * regex scan on every shader mentioning {@code texture}. The scan is now
 * one {@code indexOf} pass over the literal occurrences with exactly the
 * pattern's rulings: a call (optional regex whitespace then {@code (})
 * is kept as written, a bare standalone word renames, longer names stay
 * untouched, and a non-ASCII flank still gets the pattern's own
 * word-boundary ruling. Behaviour is identical by design, so this test
 * pins the rulings rather than failing on the original.
 */
class GlslTransformUtilsReplaceTextureSpliceContractTest {

    @Test
    void callsWithEveryRegexWhitespaceSpellingStayUntouched() {
        String source = "texture(s, uv) + texture (s, uv) + texture\t(s, uv)"
                + " + texture\n(s, uv) + texture\u000B(s, uv) + texture\f(s, uv)"
                + " + texture\r(s, uv);";
        assertSame(source, GlslTransformUtils.replaceTexture(source));
    }

    @Test
    void bareWordsRenameAndLongerNamesDoNot() {
        assertEquals("glsm_renamed_texture = texture2D(s, uv); mytexture = 1.0;"
                        + " texture_x = 2.0; float glsm_renamed_texture;",
                GlslTransformUtils.replaceTexture(
                        "texture = texture2D(s, uv); mytexture = 1.0;"
                                + " texture_x = 2.0; float texture;"));
    }

    @Test
    void nonBreakingSpaceIsNotRegexWhitespaceSoTheWordRenames() {
        assertEquals("glsm_renamed_texture\u00A0(s, uv);",
                GlslTransformUtils.replaceTexture("texture\u00A0(s, uv);"));
    }

    @Test
    void failedCallCandidateStillRenamesAndLaterCallStays() {
        assertEquals("glsm_renamed_texture texture(s, uv) + glsm_renamed_texture",
                GlslTransformUtils.replaceTexture("texture texture(s, uv) + texture"));
    }

    @Test
    void nonAsciiFlanksKeepThePatternRuling() {
        // A combining mark after the word is not a word boundary for the
        // pattern, so nothing renames; a non-ASCII letter before it is.
        String combining = "texture\u0301 = 1.0;";
        assertSame(combining, GlslTransformUtils.replaceTexture(combining));
        assertEquals("\u00E9glsm_renamed_texture = 1.0;",
                GlslTransformUtils.replaceTexture("\u00E9texture = 1.0;"));
    }
}
