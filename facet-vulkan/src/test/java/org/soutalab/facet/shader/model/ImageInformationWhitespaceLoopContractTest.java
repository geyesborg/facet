package org.soutalab.facet.shader.model;

import java.util.Random;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The name/sampler whitespace refusal scans in place instead of running
 * a {@code chars()} stream pipeline per declaration at pack load; the
 * refused set is exactly {@link Character#isWhitespace(int)} over the
 * same UTF-16 code units the stream yielded.
 */
class ImageInformationWhitespaceLoopContractTest {

    private static ImageInformation named(String name, String samplerName) {
        return new ImageInformation(name, samplerName, TextureType.TEXTURE_2D, PixelFormat.RGBA,
                InternalTextureFormat.RGBA16F, PixelType.FLOAT, 64, 32, 1, false, false, 1.0f, 1.0f);
    }

    @Test
    void matchesStreamOracleOnRandomizedStrings() {
        String alphabet = "abcXYZ_09 \t\n\r\f\u000B\u001C\u001F\u00A0\u2003\u2028\u2029\u3000\uD83D\uDE00";
        Random random = new Random(0x1822L);
        for (int trial = 0; trial < 500; trial++) {
            int length = random.nextInt(24);
            StringBuilder value = new StringBuilder(length);
            for (int i = 0; i < length; i++) {
                value.append(alphabet.charAt(random.nextInt(alphabet.length())));
            }
            String text = value.toString();
            assertEquals(text.chars().anyMatch(Character::isWhitespace),
                    ImageInformation.containsWhitespace(text));
        }
    }

    @Test
    void whitespaceSpellingsRefuseNamingTheField() {
        for (String bad : new String[] {"a b", "a\tb", "a\u2003b", "a\u2028b", " a", "a "}) {
            IllegalArgumentException name = assertThrows(IllegalArgumentException.class,
                    () -> named(bad, "sampler"));
            assertTrue(name.getMessage().startsWith("name must be"), name.getMessage());
            IllegalArgumentException sampler = assertThrows(IllegalArgumentException.class,
                    () -> named("img", bad));
            assertTrue(sampler.getMessage().startsWith("samplerName must be"), sampler.getMessage());
        }
    }

    @Test
    void nonWhitespaceLookalikesStayAccepted() {
        // Character.isWhitespace is false for the non-breaking space and
        // the zero-width space, so the original stream accepted both.
        assertFalse(ImageInformation.containsWhitespace("a\u00A0b"));
        assertFalse(ImageInformation.containsWhitespace("a\u200Bb"));
        assertEquals("a\u00A0b", named("a\u00A0b", "c\u200Bd").name());
    }

    @Test
    void plainIdentifiersStayAccepted() {
        assertFalse(ImageInformation.containsWhitespace(""));
        assertFalse(ImageInformation.containsWhitespace("colortex0"));
        assertEquals("sampler", named("img", "sampler").samplerName());
    }
}
