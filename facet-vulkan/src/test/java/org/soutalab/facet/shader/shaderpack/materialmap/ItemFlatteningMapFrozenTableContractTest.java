package org.soutalab.facet.shader.shaderpack.materialmap;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * {@code ItemFlatteningMap.MODERN_TO_LEGACY} — the 71 modern-to-legacy
 * item renames every {@code item.properties} lookup folds through — was
 * a plain {@code HashMap} filled once in the static block and only read
 * after, so a stray write could rebind a modern name (say
 * {@code oak_boat}) onto another legacy item for every later pack load
 * in the process. The table is now built once and frozen with
 * {@code Map.copyOf}; the rows and the {@code toLegacy} rulings are
 * unchanged.
 */
class ItemFlatteningMapFrozenTableContractTest {

    @Test
    void tableHoldsEveryRenameRow() {
        assertEquals(71, ItemFlatteningMap.MODERN_TO_LEGACY.size());
        assertEquals("record_13", ItemFlatteningMap.MODERN_TO_LEGACY.get("music_disc_13"));
        assertEquals("record_wait", ItemFlatteningMap.MODERN_TO_LEGACY.get("music_disc_wait"));
        assertEquals("fireworks", ItemFlatteningMap.MODERN_TO_LEGACY.get("firework_rocket"));
        assertEquals("wooden_door", ItemFlatteningMap.MODERN_TO_LEGACY.get("oak_door"));
        assertEquals("boat", ItemFlatteningMap.MODERN_TO_LEGACY.get("oak_boat"));
        assertEquals("boat", ItemFlatteningMap.MODERN_TO_LEGACY.get("mangrove_boat"));
        assertEquals("boat", ItemFlatteningMap.MODERN_TO_LEGACY.get("bamboo_raft"));
        assertEquals("book_and_quill", ItemFlatteningMap.MODERN_TO_LEGACY.get("writable_book"));
        assertEquals("eye_of_ender", ItemFlatteningMap.MODERN_TO_LEGACY.get("ender_eye"));
        assertEquals("gold_sword", ItemFlatteningMap.MODERN_TO_LEGACY.get("golden_sword"));
        assertEquals("gold_boots", ItemFlatteningMap.MODERN_TO_LEGACY.get("golden_boots"));
        assertEquals("seeds", ItemFlatteningMap.MODERN_TO_LEGACY.get("wheat_seeds"));
        assertEquals("chorus_fruit_popped",
                ItemFlatteningMap.MODERN_TO_LEGACY.get("popped_chorus_fruit"));
    }

    @Test
    void tableRefusesWrites() {
        assertThrows(UnsupportedOperationException.class,
                () -> ItemFlatteningMap.MODERN_TO_LEGACY.put("oak_boat", "spruce_boat"));
        assertThrows(UnsupportedOperationException.class,
                () -> ItemFlatteningMap.MODERN_TO_LEGACY.remove("oak_boat"));
        assertThrows(UnsupportedOperationException.class,
                () -> ItemFlatteningMap.MODERN_TO_LEGACY.clear());
        assertEquals("boat", ItemFlatteningMap.toLegacy("oak_boat"));
    }

    @Test
    void toLegacyRulingsUnchanged() {
        // Swapped pairs: which name is unmarked flips between versions.
        assertEquals("melon", ItemFlatteningMap.toLegacy("melon_slice"));
        assertEquals("melon_block", ItemFlatteningMap.toLegacy("melon"));
        assertEquals("map", ItemFlatteningMap.toLegacy("filled_map"));
        assertEquals("empty_map", ItemFlatteningMap.toLegacy("map"));
        assertEquals("snow_layer", ItemFlatteningMap.toLegacy("snow"));
        assertEquals("snow", ItemFlatteningMap.toLegacy("snow_block"));
        // Names already carrying their modern spelling have no row.
        assertNull(ItemFlatteningMap.toLegacy("spruce_boat"));
        assertNull(ItemFlatteningMap.toLegacy("golden_apple"));
        assertNull(ItemFlatteningMap.toLegacy("gold_ingot"));
        assertNull(ItemFlatteningMap.toLegacy("not_an_item"));
    }
}
