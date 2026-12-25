package org.soutalab.facet.shader.compiler;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.uniforms.PackStateBucket;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * Re-registering a program key replaces its base module (the half-res
 * recompile seat re-registers its pass key and the later registration must
 * win), so variants already folded from the previous base must not be
 * served for the new one. A blockless lowered source makes the variant the
 * base words themselves, which pins exactly which registration a cached
 * entry came from.
 */
class PackStateVariantsReregisterContractTest {

    private static final String BLOCKLESS =
            "#version 450\nlayout(location = 0) out vec4 o;\nvoid main() { o = vec4(1.0); }";

    @Test
    void reregisterDropsVariantsFoldedFromThePreviousBase() {
        PackStateVariants variants = new PackStateVariants();
        int[] first = {0x07230203, 1};
        int[] second = {0x07230203, 2};
        variants.register("pass:composite", first, BLOCKLESS);
        assertSame(first, variants.wordsFor("pass:composite", PackStateBucket.CLEAR));
        assertEquals(1, variants.variantCount());

        variants.register("pass:composite", second, BLOCKLESS);
        assertSame(second, variants.wordsFor("pass:composite", PackStateBucket.CLEAR),
                "the later registration must win over the cached variant");
        assertSame(second, variants.wordsFor("pass:composite", PackStateBucket.CLEAR),
                "repeat ask must be served the refolded cache entry");
        assertEquals(1, variants.variantCount());
    }

    @Test
    void reregisterLeavesOtherKeysVariantsCached() {
        PackStateVariants variants = new PackStateVariants();
        int[] first = {0x07230203, 1};
        int[] second = {0x07230203, 2};
        int[] other = {0x07230203, 3};
        variants.register("pass:composite", first, BLOCKLESS);
        variants.register("final", other, BLOCKLESS);
        assertSame(first, variants.wordsFor("pass:composite", PackStateBucket.CLEAR));
        assertSame(other, variants.wordsFor("final", PackStateBucket.CLEAR));
        assertEquals(2, variants.variantCount());

        variants.register("pass:composite", second, BLOCKLESS);
        assertSame(other, variants.wordsFor("final", PackStateBucket.CLEAR),
                "another key's cached variant must survive the re-registration");
        assertSame(second, variants.wordsFor("pass:composite", PackStateBucket.CLEAR));
        assertEquals(2, variants.variantCount());
    }

    @Test
    void nullRegistrationStaysANoOpAndKeepsTheCache() {
        PackStateVariants variants = new PackStateVariants();
        int[] base = {0x07230203, 1};
        variants.register("final", base, BLOCKLESS);
        assertSame(base, variants.wordsFor("final", PackStateBucket.CLEAR));

        variants.register(null, new int[]{0x07230203, 2}, BLOCKLESS);
        variants.register("final", null, BLOCKLESS);
        assertSame(base, variants.wordsFor("final", PackStateBucket.CLEAR),
                "a refused registration must not drop the live base or its variant");
        assertEquals(1, variants.variantCount());
    }
}
