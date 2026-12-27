package org.soutalab.facet.shader.shaderpack.materialmap;

import org.junit.jupiter.api.Test;

import java.util.Locale;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The {@code layer.<type>} key recognises its type name by bounds in
 * the key instead of through a substring copy lower-cased into a
 * second copy. The bounds ruling is the old pipeline's: ASCII trim,
 * any case, and Unicode lookalikes miss -- no render-type name
 * contains k, the one ASCII letter a non-ASCII character (the Kelvin
 * sign) lower-cases to, so the lower-casing never landed a spelling
 * the ASCII compare refuses.
 */
class BlockRenderTypeBoundsScanContractTest {

    /** The previous IdMap pipeline: cut the suffix out, lower-case it. */
    private static Optional<BlockRenderType> oracle(String key, int prefixLength) {
        return BlockRenderType.fromString(
                key.substring(prefixLength).toLowerCase(Locale.ROOT));
    }

    private static Optional<BlockRenderType> bounds(String key, int prefixLength) {
        return BlockRenderType.fromString(key, prefixLength, key.length());
    }

    @Test
    void layerKeysMeanTheRenderType() {
        assertEquals(Optional.of(BlockRenderType.SOLID), bounds("layer.solid", 6));
        assertEquals(Optional.of(BlockRenderType.SOLID), bounds("layer.SOLID", 6));
        assertEquals(Optional.of(BlockRenderType.CUTOUT), bounds("LAYER.CuToUt", 6));
        assertEquals(Optional.of(BlockRenderType.CUTOUT_MIPPED),
                bounds("layer.cutout_mipped", 6));
        assertEquals(Optional.of(BlockRenderType.TRANSLUCENT),
                bounds("layer. Translucent\t", 6));
        assertEquals(Optional.empty(), bounds("layer.", 6));
        assertEquals(Optional.empty(), bounds("layer.opaque", 6));
    }

    @Test
    void unicodeLookalikesStillMiss() {
        assertEquals(Optional.empty(), bounds("layer.ſolid", 6));
        assertEquals(Optional.empty(), bounds("layer.SOLİD", 6));
        assertEquals(Optional.empty(), bounds("layer.Ｓolid", 6));
        assertEquals(Optional.empty(), bounds("layer.solidK", 6));
        assertEquals(Optional.empty(), bounds("layer. solid", 6));
        assertEquals(Optional.empty(), bounds("layer.solid", 6));
    }

    @Test
    void matchesTheSubstringLowerCaseOracle() {
        String[] names = {"solid", "cutout", "cutout_mipped", "translucent"};
        for (String name : names) {
            for (int mask = 0; mask < (1 << name.length()); mask += 5) {
                StringBuilder variant = new StringBuilder(name.length());
                for (int i = 0; i < name.length(); i++) {
                    char c = name.charAt(i);
                    variant.append((mask & (1 << i)) != 0
                            ? Character.toUpperCase(c) : c);
                }
                for (String key : new String[] {
                        "layer." + variant,
                        "LAYER. " + variant + "\t",
                        "layer." + variant + "x",
                        "layer.x" + variant}) {
                    assertEquals(oracle(key, 6), bounds(key, 6), key);
                }
            }
        }
        String[] garbage = {"layer.", "layer. ", "layer.solidx", "layer.xsolid",
                "layer.cutout-mipped", "layer.cutout mipped", "layer.translucen",
                "layer.translucentt", "layer. solid", "layer.solid",
                "layer.soli", "layer.cutou", "layer.opaque", "layer.SOLID2",
                "layer.ſolid", "layer.SOLİD", "layer.Ｓolid", "layer.solidK"};
        for (String key : garbage) {
            assertEquals(oracle(key, 6), bounds(key, 6), key);
        }
        assertEquals(Optional.empty(), BlockRenderType.fromString(null, 0, 0));
    }
}
