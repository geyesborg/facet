package org.soutalab.facet.core.mcpatcher;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Perf seat 123 under #1822: {@code CitRule.layerKey} is asked for every
 * named armor sheet on every armor layer ask
 * ({@code CitArmorTextures.textureFor}), and it used to build a lowered
 * copy of the name, a seat list, {@code "_" + seat} strings, the material
 * substring and a compiled regex per entry. It now scans in place and
 * allocates nothing. These pins hold the answers exact: the four seats,
 * ASCII case-insensitivity, the material alphabet, and the refusals
 * (Kelvin/long-s spellings stay differing names, a bare seat names no
 * material, a malformed material is not a layer sheet).
 */
class CitRuleLayerKeyContractTest {

    /** The pre-seat algorithm, kept here as the reference answer. */
    private static String reference(String name) {
        StringBuilder lowered = new StringBuilder(name.length());
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            lowered.append(c >= 'A' && c <= 'Z' ? (char) (c + ('a' - 'A')) : c);
        }
        String n = lowered.toString();
        for (String seat : List.of("layer_1_overlay", "layer_2_overlay", "layer_1", "layer_2")) {
            if (n.endsWith("_" + seat) && n.length() > seat.length() + 1
                    && n.substring(0, n.length() - seat.length() - 1)
                            .matches("[a-z0-9_.-]+")) {
                return seat;
            }
        }
        return null;
    }

    @Test
    void fourSeatsAndAsciiCase() {
        assertEquals("layer_1", CitRule.layerKey("diamond_layer_1"));
        assertEquals("layer_2", CitRule.layerKey("diamond_layer_2"));
        assertEquals("layer_1_overlay", CitRule.layerKey("leather_layer_1_overlay"));
        assertEquals("layer_2_overlay", CitRule.layerKey("leather_layer_2_overlay"));
        assertEquals("layer_1", CitRule.layerKey("DIAMOND_LAYER_1"));
        assertEquals("layer_2_overlay", CitRule.layerKey("Leather_Layer_2_OVERLAY"));
        assertEquals("layer_1", CitRule.layerKey("modded.plate-2_layer_1"));
        assertEquals("layer_2", CitRule.layerKey("x_layer_1_overlay_layer_2"));
        assertEquals("layer_1", CitRule.layerKey("diamond__layer_1"));
        assertEquals("layer_1", CitRule.layerKey("-_layer_1"));
    }

    @Test
    void refusalsStayRefusals() {
        assertNull(CitRule.layerKey(""));
        assertNull(CitRule.layerKey("layer_1"));
        assertNull(CitRule.layerKey("_layer_1"));
        assertNull(CitRule.layerKey("_layer_1_overlay"));
        assertNull(CitRule.layerKey("diamond_layer_3"));
        assertNull(CitRule.layerKey("diamond_overlay"));
        assertNull(CitRule.layerKey("diamond_layer_1 "));
        assertNull(CitRule.layerKey("dia mond_layer_1"));
        assertNull(CitRule.layerKey("mod:diamond_layer_1"));
        assertNull(CitRule.layerKey("a/b_layer_1"));
        // Unicode case folds are not ASCII folds: these stay differing
        // names instead of landing as the plain sheet.
        assertNull(CitRule.layerKey("dar\u212a_layer_1"));
        assertNull(CitRule.layerKey("a\u017fsets_layer_1"));
        assertNull(CitRule.layerKey("diamond_layer_\u212a"));
    }

    @Test
    void matchesReferenceOverGeneratedNames() {
        String[] materials = {"", "a", "diamond", "DIAMOND", "a.b-c_d9", "a b", "a:b",
                "dar\u212a", "_", "-", ".", "layer_1", "x_layer_2", "x_layer_1_overlay"};
        String[] suffixes = {"", "_layer_1", "_layer_2", "_layer_1_overlay",
                "_layer_2_overlay", "_LAYER_1", "_layer_3", "layer_1", "_overlay",
                "_layer_1_overlay_overlay", "_layer_12"};
        for (String material : materials) {
            for (String suffix : suffixes) {
                String name = material + suffix;
                assertEquals(reference(name), CitRule.layerKey(name), name);
            }
        }
    }
}
