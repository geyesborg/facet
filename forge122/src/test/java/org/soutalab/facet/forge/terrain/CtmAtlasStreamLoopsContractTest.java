package org.soutalab.facet.forge.terrain;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.mcpatcher.TileRef;

// Perf seat 309: the last streams in CtmAtlas (pack list at atlas load, the
// composeCompact sprite check, the mod-texture log counts, the
// animation-only .mcmeta check, rulesRequiringGeneral, and the composed
// strip length) now walk in plain loops. These rows pin the rulings the
// streams made for the extracted helpers: empty inputs qualify the way
// anyMatch/allMatch/count/max ruled on them, matching stays exact, and the
// counts keep their drawn-then-left order.
class CtmAtlasStreamLoopsContractTest {
    private static JsonObject json(String text) {
        return new JsonParser().parse(text).getAsJsonObject();
    }

    @Test
    void onlyAnAnimationKeyIsAnimationOnly() {
        assertEquals(Set.of("animation"), CtmAtlas.ANIMATION_ONLY_KEYS);
        assertTrue(CtmAtlas.onlyKnownKeys(json("{\"animation\":{}}"),
                CtmAtlas.ANIMATION_ONLY_KEYS));
        // An empty object qualified under allMatch, and still does.
        assertTrue(CtmAtlas.onlyKnownKeys(json("{}"), CtmAtlas.ANIMATION_ONLY_KEYS));
        assertFalse(CtmAtlas.onlyKnownKeys(json("{\"animation\":{},\"texture\":{}}"),
                CtmAtlas.ANIMATION_ONLY_KEYS));
        assertFalse(CtmAtlas.onlyKnownKeys(json("{\"Animation\":{}}"),
                CtmAtlas.ANIMATION_ONLY_KEYS));
    }

    @Test
    void aNonSpriteTileIsFoundWhereverItSits() {
        assertFalse(CtmAtlas.hasNonSpriteTile(List.of()));
        assertFalse(CtmAtlas.hasNonSpriteTile(List.of(
                TileRef.sprite("a"), TileRef.sprite("b"))));
        assertTrue(CtmAtlas.hasNonSpriteTile(List.of(TileRef.SKIP_REF)));
        assertTrue(CtmAtlas.hasNonSpriteTile(List.of(
                TileRef.sprite("a"), TileRef.DEFAULT_REF, TileRef.sprite("b"))));
    }

    @Test
    void knownTextureCountsKeepDrawnThenLeft() {
        assertArrayEquals(new long[] {0, 0}, CtmAtlas.knownTextureCounts(List.of()));
        assertArrayEquals(new long[] {2, 1},
                CtmAtlas.knownTextureCounts(List.of(true, false, true)));
        assertArrayEquals(new long[] {0, 3},
                CtmAtlas.knownTextureCounts(List.of(false, false, false)));
    }

    @Test
    void stripLengthIsHighestFramePlusOne() {
        // max().orElse(0) + 1: no frames still spans one position.
        assertEquals(1, CtmAtlas.stripLength(List.of()));
        assertEquals(1, CtmAtlas.stripLength(List.of(0)));
        assertEquals(4, CtmAtlas.stripLength(List.of(2, 0, 3, 1)));
        assertEquals(3, CtmAtlas.stripLength(List.of(2, 2)));
    }
}
