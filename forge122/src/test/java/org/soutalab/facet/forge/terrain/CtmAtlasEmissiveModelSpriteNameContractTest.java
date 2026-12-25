package org.soutalab.facet.forge.terrain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

// Perf seat 137: the emissive model sprite name is scanned in place
// instead of split("/") plus a rejoin of the tail segments. These rows
// pin the split ruling the scan must keep: empty namespace, interior
// empty tail segments, trailing separators contributing nothing, and
// the .png strip.
class CtmAtlasEmissiveModelSpriteNameContractTest {
    @Test
    void assetsTexturesPathsKeepTheirModelName() {
        assertEquals("minecraft:blocks/stone",
                CtmAtlas.emissiveModelSpriteName("assets/minecraft/textures/blocks/stone.png"));
        assertEquals("minecraft:blocks/stone",
                CtmAtlas.emissiveModelSpriteName("assets/minecraft/textures/blocks/stone"));
        assertEquals("modid:a/b/c",
                CtmAtlas.emissiveModelSpriteName("assets/modid/textures/a/b/c.png"));
        // An empty namespace segment stays empty, as the split ruled.
        assertEquals(":blocks/stone",
                CtmAtlas.emissiveModelSpriteName("assets//textures/blocks/stone.png"));
        // Interior empty tail segments are kept, not collapsed.
        assertEquals("minecraft:blocks//stone",
                CtmAtlas.emissiveModelSpriteName("assets/minecraft/textures/blocks//stone.png"));
        assertEquals("minecraft:/stone",
                CtmAtlas.emissiveModelSpriteName("assets/minecraft/textures//stone.png"));
    }

    @Test
    void trailingSeparatorsAndPngStripMatchTheSplit() {
        // The split dropped trailing empty segments, so trailing
        // separators add nothing to the rejoined tail.
        assertEquals("minecraft:blocks/stone",
                CtmAtlas.emissiveModelSpriteName("assets/minecraft/textures/blocks/stone.png/"));
        assertEquals("minecraft:blocks/stone",
                CtmAtlas.emissiveModelSpriteName("assets/minecraft/textures/blocks/stone//"));
        // A tail that is only the extension strips to the bare namespace.
        assertEquals("minecraft:",
                CtmAtlas.emissiveModelSpriteName("assets/minecraft/textures/.png"));
        // Only a trailing .png strips; a lookalike suffix stays.
        assertEquals("minecraft:blocks/stone.png.bak",
                CtmAtlas.emissiveModelSpriteName("assets/minecraft/textures/blocks/stone.png.bak"));
        assertEquals("minecraft:blocks/stone.PNG",
                CtmAtlas.emissiveModelSpriteName("assets/minecraft/textures/blocks/stone.PNG"));
    }

    @Test
    void otherShapesHaveNoModelName() {
        for (String path : new String[] {
                "", "stone.png", "assets", "assets/minecraft",
                "assets/minecraft/textures", "assets/minecraft/textures/",
                // A tail of only separators is no tail at all.
                "assets/minecraft/textures//",
                "assets/minecraft/texture/blocks/stone.png",
                "asset/minecraft/textures/blocks/stone.png",
                "assetsx/minecraft/textures/blocks/stone.png",
                "x/assets/minecraft/textures/blocks/stone.png",
                "assets/minecraft/x/textures/blocks/stone.png",
                "ASSETS/minecraft/textures/blocks/stone.png"}) {
            assertNull(CtmAtlas.emissiveModelSpriteName(path), path);
        }
    }
}
