package org.soutalab.facet.shader.shaderpack;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The legacy dimension-folder scan tests every directory entry in the pack
 * root against one constant pattern, compiled once instead of per entry
 * through {@code String.matches}. The ruling is exactly the old inline
 * regex: case-insensitive {@code world}, an optional single {@code -}, then
 * one or more ASCII digits, whole name only.
 */
class ShaderPackLegacyWorldFolderPatternContractTest {

    @Test
    void sharedPatternKeepsTheOldRegexText() {
        assertEquals("(?i)world-?\\d+", ShaderPack.LEGACY_WORLD_FOLDER_PATTERN.pattern());
    }

    @Test
    void legacyWorldFoldersMatchInAnyCase() {
        assertTrue(ShaderPack.isLegacyWorldFolder("world0"));
        assertTrue(ShaderPack.isLegacyWorldFolder("world-1"));
        assertTrue(ShaderPack.isLegacyWorldFolder("world1"));
        assertTrue(ShaderPack.isLegacyWorldFolder("WORLD0"));
        assertTrue(ShaderPack.isLegacyWorldFolder("WoRlD-12"));
        assertTrue(ShaderPack.isLegacyWorldFolder("world123"));
        assertTrue(ShaderPack.isLegacyWorldFolder("world-0"));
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
        assertFalse(ShaderPack.isLegacyWorldFolder("shaders"));
        assertFalse(ShaderPack.isLegacyWorldFolder(""));
        // \d stays ASCII-only, as the inline regex ruled: a non-ASCII digit
        // or a lookalike letter does not make a dimension folder.
        assertFalse(ShaderPack.isLegacyWorldFolder("world\u0661"));
        assertFalse(ShaderPack.isLegacyWorldFolder("w\u00f6rld0"));
    }
}
