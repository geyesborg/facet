package org.soutalab.facet.shader.compiler;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.uniforms.PackStateBucket;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A resolve racing a re-register must never leave old-base words cached in
 * the new registration's tables. The base, the variant cache and the
 * distinct-words table used to be published in three separate maps, so a
 * resolve that read the old base and materialized after the re-register
 * had swapped the tables cached its old-base variant (at ordinal 1 of the
 * new distinct table) as the new base's variant, where every later ask
 * was served it. A blockless lowered source makes each variant the base
 * words themselves, which pins exactly which registration a cached entry
 * came from.
 *
 * <p>The interleaving cannot be forced from outside, so this is a bounded
 * stress: each round a resolver materializes fresh buckets in a tight loop
 * (every ask is a first sight, so every ask runs the materialization the
 * race lives in) while the main thread re-registers underneath it. The
 * invariant is checked after both threads settle, when no racing excuse
 * remains: the new base must be served, at ordinal 0, as the only distinct
 * array. On the three-map publication a round whose re-register lands
 * inside a resolve leaves the old words cached and fails that check.
 */
class PackStateVariantsReregisterRaceContractTest {

    private static final String BLOCKLESS =
            "#version 450\nlayout(location = 0) out vec4 o;\nvoid main() { o = vec4(1.0); }";

    @Test
    void aResolveRacingAReregisterNeverCachesTheOldBaseInTheNewTables() throws Exception {
        for (int round = 0; round < 200; round++) {
            PackStateVariants variants = new PackStateVariants();
            int[] first = {0x07230203, 1};
            int[] second = {0x07230203, 2};
            variants.register("pass:composite", first, BLOCKLESS);

            AtomicBoolean stop = new AtomicBoolean();
            AtomicReference<String> violation = new AtomicReference<>();
            CountDownLatch resolving = new CountDownLatch(1);
            Thread resolver = new Thread(() -> {
                int bucket = 0;
                while (!stop.get() && bucket < 1_000_000) {
                    PackStateVariants.Variant variant = variants.resolve("pass:composite", bucket++);
                    if (variant == null || (variant.words() != first && variant.words() != second)) {
                        violation.compareAndSet(null, "a racing resolve served neither base");
                        return;
                    }
                    resolving.countDown();
                }
            });
            resolver.start();
            assertTrue(resolving.await(10, TimeUnit.SECONDS), "the resolver never ran");
            variants.register("pass:composite", second, BLOCKLESS);
            stop.set(true);
            resolver.join(TimeUnit.SECONDS.toMillis(10));
            assertTrue(!resolver.isAlive(), "the resolver wedged on round " + round);
            assertNull(violation.get(), "round " + round);

            PackStateVariants.Variant settled = variants.resolve("pass:composite", PackStateBucket.CLEAR);
            assertSame(second, settled.words(),
                    "round " + round + ": old-base words stayed cached in the new registration");
            assertEquals(0, settled.ordinal(),
                    "round " + round + ": the new base resolves at ordinal 0");
            assertEquals(1, variants.distinctVariantCount("pass:composite"),
                    "round " + round + ": no old-base array entered the new distinct table");
        }
    }
}
