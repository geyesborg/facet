package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Mirror-poison tokens are ASCII: {@code Integer.parseInt} and
 * {@code Long.parseLong} accept Unicode digits through
 * {@code Character.digit}, so a fullwidth or Arabic-Indic id
 * canonicalised onto a real GL texture id (overwriting the canonical
 * entry by list order) and a fullwidth hex colour canonicalised too.
 * Such an entry is malformed and names no texture, like a
 * control-padded entry already does.
 */
class VulkanGlTexturePoisonUnicodeDigitContractTest {

    @Test
    void unicodeDigitEntriesNameNoTexture() {
        assertTrue(VulkanGlTexturePoison.parseColours("\uFF17=FFFF00FF").isEmpty(),
                "fullwidth id digit");
        assertTrue(VulkanGlTexturePoison.parseColours("\u0667=FFFF00FF").isEmpty(),
                "Arabic-Indic id digit");
        assertTrue(VulkanGlTexturePoison.parseColours("\u096D=FFFF00FF").isEmpty(),
                "Devanagari id digit");
        assertTrue(VulkanGlTexturePoison.parseColours("1\uFF12=FFFF00FF").isEmpty(),
                "mixed ASCII/fullwidth id");
        assertTrue(VulkanGlTexturePoison.parseColours("7=\uFF26\uFF26FF00FF").isEmpty(),
                "fullwidth hex colour");
        assertTrue(VulkanGlTexturePoison.parseColours("7=FFFF00F\uFF26").isEmpty(),
                "trailing fullwidth hex letter");
        assertTrue(VulkanGlTexturePoison.parseColours("7=FFFF00F\u0666").isEmpty(),
                "Arabic-Indic digit inside the hex colour");
        assertTrue(VulkanGlTexturePoison.parseIds("\uFF17").isEmpty());
        assertTrue(VulkanGlTexturePoison.parseIds("7,\u0669").contains(7));
        assertEquals(1, VulkanGlTexturePoison.parseIds("7,\u0669").size());
    }

    @Test
    void unicodeDigitEntryDoesNotOverwriteCanonicalEntry() {
        assertEquals(0xFFFF00FF,
                VulkanGlTexturePoison.parseColours("7=FFFF00FF,\uFF17=FF0000FF").get(7));
        assertEquals(1, VulkanGlTexturePoison.parseColours("7=FFFF00FF,\uFF17=FF0000FF").size());
    }

    @Test
    void asciiSpellingsAndMalformedAreUnchanged() {
        assertEquals(0xFFFF00FF, VulkanGlTexturePoison.parseColours("7=FFFF00FF").get(7));
        assertEquals(0xFFFF00FF, VulkanGlTexturePoison.parseColours(" 7 = ffff00ff ").get(7));
        assertEquals(0xFFFF00FF, VulkanGlTexturePoison.parseColours("+7=FFFF00FF").get(7));
        assertEquals(0xFFFF00FF, VulkanGlTexturePoison.parseColours("07=FFFF00FF").get(7));
        assertEquals(2, VulkanGlTexturePoison.parseColours("7=FFFF00FF,9=FF0000FF").size());
        assertTrue(VulkanGlTexturePoison.parseColours("9999999999=FFFF00FF").isEmpty(),
                "an overflowing id still names no texture");
        assertTrue(VulkanGlTexturePoison.parseColours("junk").isEmpty());
        assertTrue(VulkanGlTexturePoison.parseColours("").isEmpty());
        assertTrue(VulkanGlTexturePoison.parseColours(null).isEmpty());
        assertTrue(VulkanGlTexturePoison.parseIds("7,9").contains(9));
        assertTrue(VulkanGlTexturePoison.parseIds("junk").isEmpty());
        assertTrue(VulkanGlTexturePoison.parseIds("").isEmpty());
        assertTrue(VulkanGlTexturePoison.parseIds(null).isEmpty());
    }
}
