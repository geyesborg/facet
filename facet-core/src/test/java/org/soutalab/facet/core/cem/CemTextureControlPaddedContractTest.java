package org.soutalab.facet.core.cem;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

/**
 * A control-padded CEM {@code texture} value keeps its pad: token whitespace is ASCII, so
 * {@code \u001czombie} must miss like an em-space pad instead of landing as the canonical
 * sheet through {@code String.trim}.
 */
class CemTextureControlPaddedContractTest {

    @Test
    void canonicalAndAsciiPaddedStillResolve() {
        assertEquals("assets/minecraft/optifine/cem/zombie.png",
                CemProgram.resolveTexturePath("zombie"));
        assertEquals("assets/minecraft/optifine/cem/zombie.png",
                CemProgram.resolveTexturePath(" zombie "));
        assertEquals("assets/minecraft/optifine/cem/zombie.png",
                CemProgram.resolveTexturePath("\tzombie\r\n"));
        assertEquals("assets/minecraft/optifine/cem/zombie.png",
                CemProgram.resolveTexturePath("\u000bzombie\f"));
        assertEquals("assets/mymod/textures/zombie.png",
                CemProgram.resolveTexturePath("mymod:textures/zombie"));
    }

    @Test
    void controlPaddedNamesKeepTheirPadAndMiss() {
        assertEquals("assets/minecraft/optifine/cem/\u001czombie.png",
                CemProgram.resolveTexturePath("\u001czombie"));
        assertEquals("assets/minecraft/optifine/cem/zombie\u001d.png",
                CemProgram.resolveTexturePath("zombie\u001d"));
        assertEquals("assets/minecraft/optifine/cem/\u0001zombie.png",
                CemProgram.resolveTexturePath("\u0001zombie"));
        assertEquals("assets/minecraft/optifine/cem/\u2003zombie.png",
                CemProgram.resolveTexturePath("\u2003zombie"),
                "an em-space pad already missed; a control pad now misses the same way");
    }

    @Test
    void blankAndTraversalAreUnchanged() {
        assertNull(CemProgram.resolveTexturePath(null));
        assertNull(CemProgram.resolveTexturePath("  "));
        assertNull(CemProgram.resolveTexturePath("\u2003"));
        assertNull(CemProgram.resolveTexturePath("../escape"));
        assertNull(CemProgram.resolveTexturePath("\u001c../escape"));
    }
}
