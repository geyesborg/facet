package org.soutalab.facet.forge.mcpatcher;

import net.minecraft.util.ResourceLocation;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Pack paths are ASCII: a Unicode-whitespace/FS-GS-RS-US-only pack
 * path is a literal (non-matching) path, not a blank one. Only an
 * ASCII-blank path converts to no texture; {@code String.isBlank}
 * also reads the Unicode/control forms as blank, so such a path
 * silently dropped the layer (or fell back to the vanilla celestial
 * texture), which an NBSP-only path already did not.
 */
class FacetCustomSkyPackPathUnicodeWhitespaceContractTest {

    @Test
    void unicodeWhitespaceOnlyPackPathIsLiteralNotBlank() {
        assertEquals(new ResourceLocation("minecraft", "\u2003"),
                FacetCustomSky.toResourceLocation("\u2003"));
        assertEquals(new ResourceLocation("minecraft", "\u001c"),
                FacetCustomSky.toResourceLocation("\u001c"));
        assertEquals(new ResourceLocation("minecraft", "\u001f"),
                FacetCustomSky.toResourceLocation("\u001f"));
        assertEquals(new ResourceLocation("minecraft", "\u00a0"),
                FacetCustomSky.toResourceLocation("\u00a0"));
    }

    @Test
    void asciiBlankAndCanonicalPackPathsAreUnchanged() {
        assertEquals(new ResourceLocation("mymod", "mcpatcher/sky/world-1/moon.png"),
                FacetCustomSky.toResourceLocation("assets/mymod/mcpatcher/sky/world-1/moon.png"));
        assertEquals(new ResourceLocation("minecraft", "mcpatcher/sky/world0/sun.png"),
                FacetCustomSky.toResourceLocation("mcpatcher\\sky\\world0\\sun.png"));
        assertNull(FacetCustomSky.toResourceLocation("assets/mymod/"));
        assertNull(FacetCustomSky.toResourceLocation(""));
        assertNull(FacetCustomSky.toResourceLocation("  \t\u000b\f"));
        assertNull(FacetCustomSky.toResourceLocation(null));
    }
}
