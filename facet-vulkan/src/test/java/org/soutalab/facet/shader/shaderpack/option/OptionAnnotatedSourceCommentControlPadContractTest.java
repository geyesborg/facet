package org.soutalab.facet.shader.shaderpack.option;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The comment-description trims in OptionAnnotatedSource (const,
 * boolean #define, value #define) used String.trim, which strips
 * every control at or below space, so a description padded with an
 * FS-GS-RS-US or other control landed as the canonical text
 * instead of keeping its pad. GLSL whitespace is ASCII, the
 * line-level trims in the same file already strip ASCII only, and
 * an em-space pad already stayed. These pins run the
 * control-padded boolean-define and const-bool descriptions
 * through OptionAnnotatedSource (value descriptions pass on to
 * StringOption.create, whose own comment trim is a separate
 * seat); canonical, ASCII-padded and em-space-padded descriptions
 * are unchanged.
 */
class OptionAnnotatedSourceCommentControlPadContractTest {

    @Test
    void controlPaddedDescriptionsKeepTheirPad() {
        OptionAnnotatedSource source = new OptionAnnotatedSource(
                "#define BLOOM // \u001cQuality\n"
                        + "#define FOG // Quality\u001f\n"
                        + "const bool generateShadowMipmap = true; // \u0001Quality\n");
        assertEquals("\u001cQuality",
                source.getBooleanOptions().get(0).getComment().orElse(null));
        assertEquals("Quality\u001f",
                source.getBooleanOptions().get(1).getComment().orElse(null));
        assertEquals("\u0001Quality",
                source.getBooleanOptions().get(2).getComment().orElse(null));
    }

    @Test
    void canonicalAsciiAndEmSpaceDescriptionsUnchanged() {
        OptionAnnotatedSource source = new OptionAnnotatedSource(
                "#define BLOOM // Quality\n"
                        + "#define FOG //   Quality  \n"
                        + "#define HAZE // \u2003Quality\n"
                        + "const bool generateShadowMipmap = true; // Quality\n");
        assertEquals("Quality",
                source.getBooleanOptions().get(0).getComment().orElse(null));
        assertEquals("Quality",
                source.getBooleanOptions().get(1).getComment().orElse(null));
        assertEquals("\u2003Quality",
                source.getBooleanOptions().get(2).getComment().orElse(null));
        assertEquals("Quality",
                source.getBooleanOptions().get(3).getComment().orElse(null));
    }
}
