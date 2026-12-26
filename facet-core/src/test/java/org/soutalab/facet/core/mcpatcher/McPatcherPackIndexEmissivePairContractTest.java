package org.soutalab.facet.core.mcpatcher;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The index's three lists refuse a null element at construction
 * (List.copyOf), but the emissive map's LinkedHashMap copy retained a
 * null base or sheet path: the pair froze into the installed index
 * and died unnamed where the atlas stitches and binds it. The
 * scanner's EmissiveTextures.pairs() pairs listed paths only, so a
 * null half can only come from a direct caller and is refused where
 * the table is built, like the sibling lists.
 */
class McPatcherPackIndexEmissivePairContractTest {

    private static McPatcherPackIndex indexWith(Map<String, String> emissive) {
        return new McPatcherPackIndex(List.of(), List.of(), List.of(), null, emissive);
    }

    @Test
    void nullEmissiveBasePathIsRefusedAtConstruction() {
        Map<String, String> emissive = new LinkedHashMap<>();
        emissive.put("assets/minecraft/textures/blocks/glass.png",
                "assets/minecraft/textures/blocks/glass_e.png");
        emissive.put(null, "assets/minecraft/textures/blocks/stone_e.png");

        NullPointerException refused = assertThrows(NullPointerException.class,
                () -> indexWith(emissive));
        assertTrue(refused.getMessage().contains("emissiveTextures base path"),
                refused.getMessage());
    }

    @Test
    void nullEmissiveSheetPathIsRefusedAtConstruction() {
        Map<String, String> emissive = new LinkedHashMap<>();
        emissive.put("assets/minecraft/textures/blocks/glass.png", null);

        NullPointerException refused = assertThrows(NullPointerException.class,
                () -> indexWith(emissive));
        assertTrue(refused.getMessage().contains("emissiveTextures sheet path"),
                refused.getMessage());
    }

    @Test
    void validPairsKeepProducerOrderAndStayFrozen() {
        Map<String, String> emissive = new LinkedHashMap<>();
        emissive.put("z.png", "z_e.png");
        emissive.put("a.png", "a_e.png");
        McPatcherPackIndex index = indexWith(emissive);
        emissive.clear();

        assertEquals(List.of("z.png", "a.png"),
                List.copyOf(index.emissiveTextures().keySet()));
        assertEquals("a_e.png", index.emissiveTextures().get("a.png"));
        assertThrows(UnsupportedOperationException.class,
                () -> index.emissiveTextures().put("late.png", "late_e.png"));
    }
}
