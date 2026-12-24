package org.soutalab.facet.forge.gui;

import it.unimi.dsi.fastutil.objects.Reference2IntOpenHashMap;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.ToIntFunction;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Perf seat 112 under #1822: {@code GuiItemBakeController.detectorBits} probed an
 * {@code IdentityHashMap<IBakedModel, Integer>} on every GUI item draw
 * ({@code hasAnimatedSprite} and {@code hasAnyQuad} both ask through it), so the
 * steady state dereferenced a boxed {@code Integer} per probe. The memo is now a
 * {@link Reference2IntOpenHashMap}, which keys by identity exactly as
 * {@code IdentityHashMap} did and answers the probe primitively. The -1 default
 * return separates "absent" from a stored 0 (a quad-less, unanimated model),
 * since the scan only ever returns bits 0..3; the 512-entry cap clear, the
 * resource-reload clear and the throwing-scan-is-not-memoized rule are unchanged.
 */
class GuiItemBakeDetectorPrimitiveContractTest {

    @Test
    @DisplayName("the detector memo is primitive-valued and identity-keyed, sentinel intact")
    void memoIsPrimitive() throws Exception {
        String source = readSource(
                "org/soutalab/facet/forge/gui/GuiItemBakeController.java");
        assertFalse(source.contains("IdentityHashMap<IBakedModel, Integer>"),
                "no boxed Integer detector memo left");
        assertTrue(source.contains(
                        "Reference2IntOpenHashMap<IBakedModel> detectorCache"),
                "the detector memo must be the primitive-valued identity table");
        assertTrue(source.contains("this.detectorCache.defaultReturnValue(-1);"),
                "absent must stay distinct from a stored 0");
        assertTrue(source.contains("int cached = this.detectorCache.getInt(model);"),
                "the probe must answer primitively");
        assertTrue(source.contains("this.detectorCache.put(model, bits);"),
                "the miss path must store the scanned bits primitively");
        assertTrue(source.contains("this.detectorCache.clear();"),
                "cap and reload clears stay");
    }

    /** Mirror of the production detectorBits probe over the same table shape. */
    private static final class DetectorMemo {
        private static final int CAP = 512;
        private final Reference2IntOpenHashMap<Object> cache =
                new Reference2IntOpenHashMap<>(64);

        DetectorMemo() {
            this.cache.defaultReturnValue(-1);
        }

        int bits(Object model, ToIntFunction<Object> scan) {
            int cached = this.cache.getInt(model);
            if (cached >= 0) {
                return cached;
            }
            int bits = scan.applyAsInt(model);
            if (this.cache.size() >= CAP) {
                this.cache.clear();
            }
            this.cache.put(model, bits);
            return bits;
        }

        void clear() {
            this.cache.clear();
        }

        int size() {
            return this.cache.size();
        }
    }

    /** Equal to every other instance, same hash: identity keying must still split them. */
    private static final class EqualKey {
        @Override
        public boolean equals(Object other) {
            return other instanceof EqualKey;
        }

        @Override
        public int hashCode() {
            return 42;
        }
    }

    @Test
    @DisplayName("a stored 0 is a hit, not absent, and a hit never rescans")
    void storedZeroIsAHit() {
        DetectorMemo memo = new DetectorMemo();
        Object quadLess = new Object();
        AtomicInteger scans = new AtomicInteger();

        assertEquals(0, memo.bits(quadLess, m -> {
            scans.incrementAndGet();
            return 0;
        }), "quad-less, unanimated model scans to bits 0");
        assertEquals(0, memo.bits(quadLess, m -> {
            scans.incrementAndGet();
            return 3;
        }), "the stored 0 answers, not a rescan");
        assertEquals(1, scans.get(), "steady-state hit must not rescan");
        assertEquals(1, memo.size());
    }

    @Test
    @DisplayName("keying is by identity: equal-but-distinct models hold separate bits")
    void identityKeying() {
        DetectorMemo memo = new DetectorMemo();
        EqualKey first = new EqualKey();
        EqualKey second = new EqualKey();

        assertEquals(1, memo.bits(first, m -> 1));
        assertEquals(2, memo.bits(second, m -> 2),
                "an equal model is a different memo entry, as IdentityHashMap had it");
        assertEquals(1, memo.bits(first, m -> 3), "first model's bits are its own");
        assertEquals(2, memo.size());
    }

    @Test
    @DisplayName("reload clear empties the memo and keeps absent distinct from stored 0")
    void clearKeepsSentinel() {
        DetectorMemo memo = new DetectorMemo();
        Object model = new Object();
        AtomicInteger scans = new AtomicInteger();

        assertEquals(0, memo.bits(model, m -> {
            scans.incrementAndGet();
            return 0;
        }));
        memo.clear();
        assertEquals(0, memo.size());
        assertEquals(3, memo.bits(model, m -> {
            scans.incrementAndGet();
            return 3;
        }), "after the clear the model rescans; the -1 default survived the clear");
        assertEquals(2, scans.get());
        assertEquals(3, memo.bits(model, m -> {
            scans.incrementAndGet();
            return 0;
        }), "the rescanned bits are the stored answer now");
        assertEquals(2, scans.get(), "no third scan: the stored entry is a hit");
    }

    @Test
    @DisplayName("the 512 cap clears on the next miss, and a throwing scan stores nothing")
    void capAndThrowingScan() {
        DetectorMemo memo = new DetectorMemo();
        for (int i = 0; i < 512; i++) {
            Object model = new Object();
            assertEquals(2, memo.bits(model, m -> 2));
        }
        assertEquals(512, memo.size());
        Object overflow = new Object();
        assertEquals(1, memo.bits(overflow, m -> 1));
        assertEquals(1, memo.size(), "cap clear drops the table, then the new entry lands");
        assertEquals(1, memo.bits(overflow, m -> 3), "the overflow entry itself is kept");

        Object throwing = new Object();
        assertThrows(RuntimeException.class, () -> memo.bits(throwing, m -> {
            throw new RuntimeException("quad query failed");
        }));
        assertEquals(1, memo.size(), "a throwing scan is not memoized");
        assertEquals(2, memo.bits(throwing, m -> 2),
                "the next ask rescans the throwing model");
    }

    private static String readSource(String relPath) throws Exception {
        Path[] candidates = {
                Paths.get("forge122/src/main/java").resolve(relPath),
                Paths.get("src/main/java").resolve(relPath),
                Paths.get("../forge122/src/main/java").resolve(relPath),
        };
        for (Path p : candidates) {
            if (Files.isRegularFile(p)) {
                return Files.readString(p).replace("\r\n", "\n");
            }
        }
        throw new IllegalStateException("source file not found: " + relPath);
    }
}
