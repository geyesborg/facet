package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Property whitespace is ASCII: a control-padded
 * {@code facet.vulkan.mirrorPoison} entry is malformed and names no
 * texture like an em-space pad already does, instead of poisoning as
 * canonical because {@code String.trim} removed the pad.
 */
class VulkanGlTexturePoisonControlPaddedContractTest {

    @Test
    void controlPaddedEntriesNameNoTexture() {
        assertTrue(VulkanGlTexturePoison.parseColours("\u001c7=FFFF00FF").isEmpty());
        assertTrue(VulkanGlTexturePoison.parseColours("7=FFFF00FF\u001d").isEmpty());
        assertTrue(VulkanGlTexturePoison.parseColours("\u00017=FFFF00FF\u0001").isEmpty());
        assertTrue(VulkanGlTexturePoison.parseColours(" \u001c7=FFFF00FF ").isEmpty());
        assertTrue(VulkanGlTexturePoison.parseIds("\u001c7").isEmpty());
        assertTrue(VulkanGlTexturePoison.parseIds("7\u001d").isEmpty());
    }

    @Test
    void unicodePaddedEntriesStillNameNoTexture() {
        assertTrue(VulkanGlTexturePoison.parseColours("\u20037=FFFF00FF").isEmpty());
        assertTrue(VulkanGlTexturePoison.parseColours("7=FFFF00FF\u2003").isEmpty());
        assertTrue(VulkanGlTexturePoison.parseIds("\u20037").isEmpty());
    }

    @Test
    void canonicalAsciiPaddedAndMalformedAreUnchanged() {
        assertEquals(0xFFFF00FF, VulkanGlTexturePoison.parseColours("7=FFFF00FF").get(7));
        assertEquals(0xFFFF00FF, VulkanGlTexturePoison.parseColours(" 7 = FFFF00FF ").get(7));
        assertEquals(0x80112233, VulkanGlTexturePoison.parseColours("\t7=80112233\n").get(7));
        assertEquals(0x80112233, VulkanGlTexturePoison.parseColours("\u000b7=80112233\u000c").get(7));
        assertEquals(2, VulkanGlTexturePoison.parseColours("7=FFFF00FF,9=FF0000FF").size());
        assertTrue(VulkanGlTexturePoison.parseColours("junk").isEmpty());
        assertTrue(VulkanGlTexturePoison.parseColours("").isEmpty());
        assertTrue(VulkanGlTexturePoison.parseColours(null).isEmpty());
        assertTrue(VulkanGlTexturePoison.parseIds("7,9").contains(7));
        assertTrue(VulkanGlTexturePoison.parseIds(" 7 , 9 ").contains(9));
        assertTrue(VulkanGlTexturePoison.parseIds("junk").isEmpty());
        assertTrue(VulkanGlTexturePoison.parseIds("").isEmpty());
        assertTrue(VulkanGlTexturePoison.parseIds(null).isEmpty());
    }
}
