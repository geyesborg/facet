package org.soutalab.facet.core.cem;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Texture values are ASCII: a Unicode-whitespace/FS-GS-RS-US-only
 * root texture is a literal (non-matching) sheet name, not a blank
 * one, and a control pad stays on the name. Only an ASCII-blank
 * value resolves to no sheet; {@code String.isBlank} also reads the
 * Unicode/control forms as blank and {@code String.trim} strips the
 * control pad, which an NBSP-only value already did not.
 */
class CemProgramTextureUnicodeWhitespaceContractTest {

    @Test
    void unicodeWhitespaceOnlyTextureIsLiteralNotBlank() {
        assertEquals("assets/minecraft/optifine/cem/\u2003.png",
                CemProgram.resolveTexturePath("\u2003"));
        assertEquals("assets/minecraft/optifine/cem/\u001c.png",
                CemProgram.resolveTexturePath("\u001c"));
        assertEquals("assets/minecraft/optifine/cem/\u001f.png",
                CemProgram.resolveTexturePath("\u001f"));
        assertEquals("assets/minecraft/optifine/cem/\u00a0.png",
                CemProgram.resolveTexturePath("\u00a0"));
        assertEquals("assets/minecraft/optifine/cem/\u001ccow.png",
                CemProgram.resolveTexturePath("\u001ccow"));
    }

    @Test
    void asciiBlankAndCanonicalTexturesAreUnchanged() {
        assertEquals("assets/minecraft/optifine/cem/cow.png",
                CemProgram.resolveTexturePath("cow"));
        assertEquals("assets/minecraft/optifine/cem/cow.png",
                CemProgram.resolveTexturePath("  cow.png  "));
        assertEquals("assets/mymod/textures/cow.png",
                CemProgram.resolveTexturePath("mymod:textures/cow"));
        assertNull(CemProgram.resolveTexturePath("../cow"));
        assertNull(CemProgram.resolveTexturePath(""));
        assertNull(CemProgram.resolveTexturePath("  \t\u000b\f"));
        assertNull(CemProgram.resolveTexturePath(null));
    }
}
