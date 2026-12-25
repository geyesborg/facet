package org.soutalab.facet.shader.compiler;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.uniforms.PackStateBucket;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * {@link PackStateVariants#wordsFor} probes both variant tables get-first
 * instead of paying two {@code ConcurrentHashMap.computeIfAbsent}
 * synchronizations (and a capturing lambda) on every pipeline resolution.
 * The answers must not move: a blockless program's variant is its base
 * words by identity, repeat asks return the cached instance, each bucket
 * materializes exactly one entry, and an unregistered program stays null.
 */
class PackStateVariantsGetFirstContractTest {

    private static final String BLOCKLESS =
            "#version 450\nlayout(location = 0) out vec4 o;\nvoid main() { o = vec4(1.0); }";

    @Test
    void blocklessVariantIsBaseWordsByIdentityAcrossRepeatAsks() {
        PackStateVariants variants = new PackStateVariants();
        int[] base = {0x07230203, 0x00010000, 0, 42};
        variants.register("final", base, BLOCKLESS);

        assertSame(base, variants.wordsFor("final", PackStateBucket.CLEAR));
        assertSame(base, variants.wordsFor("final", PackStateBucket.CLEAR),
                "repeat ask must be served the cached entry");
        assertEquals(1, variants.variantCount());
    }

    @Test
    void eachBucketMaterializesExactlyOneEntry() {
        PackStateVariants variants = new PackStateVariants();
        int[] base = {1, 2, 3};
        variants.register("composite1", base, BLOCKLESS);

        assertSame(base, variants.wordsFor("composite1", PackStateBucket.CLEAR));
        assertSame(base, variants.wordsFor("composite1", PackStateBucket.RAIN));
        assertSame(base, variants.wordsFor("composite1", PackStateBucket.RAIN));
        assertEquals(2, variants.variantCount());
    }

    @Test
    void unregisteredProgramStaysNullAndRegistersNothing() {
        PackStateVariants variants = new PackStateVariants();
        assertNull(variants.wordsFor("nope", PackStateBucket.CLEAR));
        variants.register(null, new int[]{1}, BLOCKLESS);
        variants.register("final", null, BLOCKLESS);
        assertNull(variants.wordsFor("final", PackStateBucket.CLEAR));
        assertEquals(0, variants.variantCount());
    }
}
