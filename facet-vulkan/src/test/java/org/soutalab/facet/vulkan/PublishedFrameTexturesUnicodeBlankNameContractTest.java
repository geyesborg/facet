package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * A named-target name is a literal key: {@code syncNamedTargets} publishes
 * spec names verbatim. Gating {@code putNamedPublished} with
 * {@code String.isBlank} refused a Unicode-whitespace-only or
 * FS-GS-RS-US-only name as blank, even though only an ASCII-blank name is
 * no name at all.
 */
class PublishedFrameTexturesUnicodeBlankNameContractTest {

    private static PublishedFrameTextures.NamedTargetTexture texture(String name) {
        return new PublishedFrameTextures.NamedTargetTexture(
                name, 1L, 2L, 3L, 4, 5, 6, false, false, 7, 8L);
    }

    @Test
    void canonicalAndAsciiBlankFormsUnchanged() {
        PublishedFrameTextures textures = new PublishedFrameTextures();
        textures.putNamedPublished(texture("colortex0"));
        assertNotNull(textures.publishedNamed("colortex0"));
        assertEquals(1, textures.publishedNamedCount());
        assertThrows(IllegalArgumentException.class,
                () -> textures.putNamedPublished(texture("")));
        assertThrows(IllegalArgumentException.class,
                () -> textures.putNamedPublished(texture(" \t\r\n\u000b\f")));
        assertThrows(IllegalArgumentException.class,
                () -> textures.putNamedPublished(texture(null)));
        assertThrows(IllegalArgumentException.class,
                () -> textures.putNamedPublished(null));
        assertNull(textures.publishedNamed("missing"));
        assertEquals(1, textures.publishedNamedCount());
    }

    @Test
    void unicodeWhitespaceOnlyNameIsLiteral() {
        PublishedFrameTextures textures = new PublishedFrameTextures();
        textures.putNamedPublished(texture("\u2003"));
        assertNotNull(textures.publishedNamed("\u2003"), "em-space-only name");
        textures.putNamedPublished(texture("\u001c"));
        assertNotNull(textures.publishedNamed("\u001c"), "FS-only name");
        textures.putNamedPublished(texture("\u001f"));
        assertNotNull(textures.publishedNamed("\u001f"), "US-only name");
        assertEquals(3, textures.publishedNamedCount());
    }
}
