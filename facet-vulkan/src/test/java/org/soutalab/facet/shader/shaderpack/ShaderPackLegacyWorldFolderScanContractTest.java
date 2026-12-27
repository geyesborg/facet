package org.soutalab.facet.shader.shaderpack;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Perf seat 420 (#1822): isLegacyWorldFolder ran the compiled
 * (?i)world-?\d+ pattern's Matcher for every directory entry in the
 * pack root. The name is now scanned in place and the pattern field
 * is gone. The ruling must stay exactly the old pattern's: ASCII
 * case-insensitive "world", an optional single '-', then one or
 * more ASCII digits, whole name only; null still throws.
 */
class ShaderPackLegacyWorldFolderScanContractTest {

    @Test
    void legacyWorldFoldersMatchInAnyCase() {
        assertTrue(ShaderPack.isLegacyWorldFolder("world0"));
        assertTrue(ShaderPack.isLegacyWorldFolder("world-1"));
        assertTrue(ShaderPack.isLegacyWorldFolder("WORLD1"));
        assertTrue(ShaderPack.isLegacyWorldFolder("WoRlD-12"));
        assertTrue(ShaderPack.isLegacyWorldFolder("world123"));
        assertTrue(ShaderPack.isLegacyWorldFolder("world-0"));
        assertTrue(ShaderPack.isLegacyWorldFolder("world007"));
    }

    @Test
    void lookalikesStayOut() {
        assertFalse(ShaderPack.isLegacyWorldFolder("world"));
        assertFalse(ShaderPack.isLegacyWorldFolder("world-"));
        assertFalse(ShaderPack.isLegacyWorldFolder("world--1"));
        assertFalse(ShaderPack.isLegacyWorldFolder("world+1"));
        assertFalse(ShaderPack.isLegacyWorldFolder("world 1"));
        assertFalse(ShaderPack.isLegacyWorldFolder("world1a"));
        assertFalse(ShaderPack.isLegacyWorldFolder("xworld0"));
        assertFalse(ShaderPack.isLegacyWorldFolder("world0x"));
        assertFalse(ShaderPack.isLegacyWorldFolder("world0\n"));
        assertFalse(ShaderPack.isLegacyWorldFolder("shaders"));
        assertFalse(ShaderPack.isLegacyWorldFolder(""));
        assertFalse(ShaderPack.isLegacyWorldFolder("worl0"));
        assertFalse(ShaderPack.isLegacyWorldFolder("worlds0"));
        // \d and (?i) stay ASCII-only, as the old pattern ruled.
        assertFalse(ShaderPack.isLegacyWorldFolder("world\u0661"));
        assertFalse(ShaderPack.isLegacyWorldFolder("w\u00f6rld0"));
        assertFalse(ShaderPack.isLegacyWorldFolder("world\uff11"));
    }

    @Test
    void nullNameStillThrows() {
        assertThrows(NullPointerException.class,
                () -> ShaderPack.isLegacyWorldFolder(null));
    }
}
