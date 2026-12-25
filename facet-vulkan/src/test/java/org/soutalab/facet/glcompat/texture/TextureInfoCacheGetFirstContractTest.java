package org.soutalab.facet.glcompat.texture;

import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntFunction;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Perf seat 111 under #1822: {@code TextureInfoCache.getInfo} probed its
 * {@link Int2ObjectMap} with {@code cache.computeIfAbsent(id, TextureInfo::new)}.
 * fastutil 7.1.0 (the compile-time floor) gives {@code Int2ObjectMap} no primitive
 * {@code computeIfAbsent}, so that call resolved to {@code Map}'s boxed default and
 * boxed the texture id on every call, on the GL texture-state path
 * ({@code TextureBinding}, {@code GLSMTextures}, {@code Uniforms},
 * {@code FragmentKey}, {@code GLStateManager} all ask through here). The probe is
 * now get-first through the primitive {@code get(int)}/{@code put(int, V)} pair.
 * Stored values are never null (the get-first helper is the only put and stores the
 * fresh instance), so a null get is exactly "absent", as {@code computeIfAbsent}
 * treated it; id 0 is a real entry (only negative ids are refused, before the
 * probe), and the splash-phase lock still wraps the whole get/put pair.
 */
class TextureInfoCacheGetFirstContractTest {

    @Test
    @DisplayName("the getInfo probe is get-first through the primitive pair, splash lock intact")
    void probeIsGetFirst() throws Exception {
        String source = readSource(
                "org/soutalab/facet/glcompat/texture/TextureInfoCache.java");
        assertFalse(source.contains("return cache.computeIfAbsent")
                        || source.contains("= cache.computeIfAbsent"),
                "no boxed Map.computeIfAbsent probe on the texture-state path");
        assertTrue(source.contains("TextureInfo info = cache.get(id);"),
                "the probe must start with the primitive get");
        assertTrue(source.contains("cache.put(id, info);"),
                "the miss path must store the fresh instance primitively");
        assertTrue(source.contains("if (id < 0) return null;"),
                "negative ids are still refused before the probe");
        assertTrue(source.contains("lock.lock();")
                        && source.contains("return getOrCreate(id);"),
                "the splash-phase lock still wraps the get/put pair");
    }

    /** Mirror of the production get-first probe over the same primitive table shape. */
    private static Object getOrCreate(Int2ObjectMap<Object> cache, int id,
                                      IntFunction<Object> factory) {
        Object info = cache.get(id);
        if (info == null) {
            info = factory.apply(id);
            cache.put(id, info);
        }
        return info;
    }

    @Test
    @DisplayName("a hit never creates again and returns the stored instance itself")
    void hitNeverCreates() {
        Int2ObjectMap<Object> cache = new Int2ObjectOpenHashMap<>();
        AtomicInteger creates = new AtomicInteger();
        IntFunction<Object> factory = id -> {
            creates.incrementAndGet();
            return new Object();
        };

        Object first = getOrCreate(cache, 7, factory);
        assertEquals(1, creates.get(), "absent id creates exactly once");
        Object second = getOrCreate(cache, 7, factory);
        assertEquals(1, creates.get(), "steady-state hit must not create again");
        assertSame(first, second, "hit returns the stored instance itself");
        assertEquals(1, cache.size());
    }

    @Test
    @DisplayName("id 0 is stored as a real entry and distinct ids stay distinct")
    void zeroIdIsARealEntry() {
        Int2ObjectMap<Object> cache = new Int2ObjectOpenHashMap<>();
        AtomicInteger creates = new AtomicInteger();
        IntFunction<Object> factory = id -> {
            creates.incrementAndGet();
            return new Object();
        };

        Object zero = getOrCreate(cache, 0, factory);
        assertTrue(cache.containsKey(0), "id 0 is stored, not treated as absent");
        assertSame(zero, getOrCreate(cache, 0, factory));
        assertEquals(1, creates.get(), "the stored id-0 entry is a hit, not a re-create");

        Object other = getOrCreate(cache, 1, factory);
        assertEquals(2, creates.get());
        assertFalse(zero == other, "distinct ids hold distinct instances");
        assertEquals(2, cache.size());
    }

    private static String readSource(String relPath) throws Exception {
        Path[] candidates = {
                Paths.get("facet-vulkan/src/main/java").resolve(relPath),
                Paths.get("src/main/java").resolve(relPath),
                Paths.get("../facet-vulkan/src/main/java").resolve(relPath),
        };
        for (Path p : candidates) {
            if (Files.isRegularFile(p)) {
                return Files.readString(p).replace("\r\n", "\n");
            }
        }
        throw new IllegalStateException("source file not found: " + relPath);
    }
}
