package org.soutalab.facet.forge.mcpatcher;

import java.lang.ref.WeakReference;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Perf-seat contract for the {@code CemRenderRuntime} part cache probe (issue #1822 seat 106).
 * <p>
 * {@code applyLocked} runs per CEM entity per frame and the steady state is always a
 * {@code PART_CACHE} hit, so the probe is get-first: a capturing {@code computeIfAbsent}
 * mapping lambda would allocate on every call for a branch that is almost never taken.
 * The seat itself is game-bound (live model/entity in the render mixin), so the probe
 * shape is pinned at the source seam, explicitly (structural-pin label, AGENTS.md /
 * issue #451), and the get-first semantics it relies on are executed below on a mirror
 * of the same table shape: stored values are never null (an empty resolved table stores
 * an empty map, which {@code isCemDriven}'s {@code containsKey} relies on), so a null
 * get is exactly "absent", and resolution happens before storing so a failing resolve
 * stores nothing, exactly as {@code computeIfAbsent} behaved.
 */
class CemPartCacheGetFirstContractTest {

    @Test
    void partCacheProbeIsGetFirstWithNoCapturingLambda() throws Exception {
        String runtime = readSource(
                "org/soutalab/facet/forge/mcpatcher/CemRenderRuntime.java");
        assertTrue(runtime.contains(
                        "Map<String, WeakReference<ModelRenderer>> parts = PART_CACHE.get(model);"),
                "the per-frame part-cache probe must be a plain get");
        assertTrue(runtime.contains("if (parts == null) {"),
                "resolution must run only on the absent branch");
        assertTrue(runtime.contains("PART_CACHE.put(model, parts);"),
                "the miss path must store the resolved table, empty or not");
        assertFalse(runtime.contains("PART_CACHE.computeIfAbsent"),
                "no capturing computeIfAbsent lambda on the per-entity-per-frame path");
        assertTrue(runtime.contains("private static synchronized void applyLocked"),
                "the get/put pair stays atomic under applyLocked's lock");
        assertTrue(runtime.contains("PART_CACHE.containsKey(model)"),
                "isCemDriven still keys off presence, including an empty stored table");
    }

    /** Mirror of the production probe over the same WeakHashMap-of-weak-values shape. */
    private static Map<String, WeakReference<Object>> probe(
            Map<Object, Map<String, WeakReference<Object>>> cache, Object model,
            Supplier<Map<String, Object>> resolver) {
        Map<String, WeakReference<Object>> parts = cache.get(model);
        if (parts == null) {
            Map<String, Object> resolved = resolver.get();
            parts = new LinkedHashMap<>(resolved.size());
            for (Map.Entry<String, Object> e : resolved.entrySet()) {
                parts.put(e.getKey(), new WeakReference<>(e.getValue()));
            }
            cache.put(model, parts);
        }
        return parts;
    }

    @Test
    void hitNeverResolvesAndMissResolvesOnce() {
        Map<Object, Map<String, WeakReference<Object>>> cache = new WeakHashMap<>();
        Object model = new Object();
        Object part = new Object();
        AtomicInteger resolves = new AtomicInteger();
        Supplier<Map<String, Object>> resolver = () -> {
            resolves.incrementAndGet();
            return Map.of("head", part);
        };

        Map<String, WeakReference<Object>> first = probe(cache, model, resolver);
        assertEquals(1, resolves.get(), "absent model resolves exactly once");
        assertSame(part, first.get("head").get(), "resolved part is cached weakly");

        Map<String, WeakReference<Object>> second = probe(cache, model, resolver);
        assertEquals(1, resolves.get(), "steady-state hit must not resolve again");
        assertSame(first, second, "hit returns the stored table itself");
    }

    @Test
    void emptyResolvedTableIsStoredSoPresenceStillAnswers() {
        Map<Object, Map<String, WeakReference<Object>>> cache = new WeakHashMap<>();
        Object model = new Object();
        AtomicInteger resolves = new AtomicInteger();
        Supplier<Map<String, Object>> resolver = () -> {
            resolves.incrementAndGet();
            return Map.of();
        };

        Map<String, WeakReference<Object>> parts = probe(cache, model, resolver);
        assertTrue(parts.isEmpty(), "empty resolution stays empty");
        assertTrue(cache.containsKey(model),
                "empty table is stored, so a containsKey presence check still answers true");
        probe(cache, model, resolver);
        assertEquals(1, resolves.get(), "stored empty table is a hit, not a re-resolve");
    }

    @Test
    void failingResolveStoresNothing() {
        Map<Object, Map<String, WeakReference<Object>>> cache = new WeakHashMap<>();
        Object model = new Object();
        try {
            probe(cache, model, () -> {
                throw new IllegalStateException("resolve failed");
            });
        } catch (IllegalStateException expected) {
            // Resolution happens before storing, as computeIfAbsent behaved.
        }
        assertFalse(cache.containsKey(model), "a failing resolve must store nothing");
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
