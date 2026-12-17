package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.shader.PackExecutionPlan.BarrierSpec;
import org.soutalab.facet.core.shader.PackExecutionPlan.OrderedPass.CompositePass;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contracts for the #1822 next29 seat: the PackFrameExecutor timing seats of
 * the next25 census - rank 1 (mergeStageTiming boxed every delta into a
 * cleared-every-frame Map, recreating its entries, ~1.7-2.2 KB/frame),
 * rank 3 (timingLabel concatenated a fresh String per harvested span),
 * rank 20 (readBackTimings allocated a new String[] of stage names per
 * frame) and rank 21 (three keySet().removeIf calls allocated iterators
 * per frame).
 *
 * <p>The harvest now accumulates into the primitive {@code StageTimingSums}
 * scratch (parallel label/value arrays reused across frames; boxing only
 * when the final distinct labels are published into the persistent map),
 * timing labels are resolved once per distinct pass, the fullscreen total
 * is three explicit lookups, and stale prefixed sub-spans are dropped by
 * removing the explicitly tracked published labels.
 *
 * <p>The {@code StageTimingSums} behaviour is executed directly below
 * against the Map-based reference implementation. The remaining pins are
 * structural: the harvest itself only runs against a live Vulkan device,
 * so the absence of the allocating shapes in the converted seats is the
 * load-bearing half of this contract - here the code's shape itself is
 * the contract, because the allocations being removed exist only as
 * those shapes.
 */
class Pack1822Next29ContractTest {

    private static final Path EXECUTOR = Paths.get(
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackFrameExecutor.java");

    private static String source() throws IOException {
        Path p = EXECUTOR;
        if (!Files.exists(p)) {
            p = Paths.get("..").resolve(EXECUTOR);
        }
        return Files.readString(p);
    }

    @Test
    void primitiveSumsMatchTheMapReferenceIncludingParentAggregation() {
        Map<String, Long> reference = new LinkedHashMap<>();
        PackFrameExecutor.StageTimingSums sums = new PackFrameExecutor.StageTimingSums();
        String[] labels = {"shadow", "shadow", "composite:composite", "composite:composite1",
                "deferred:deferred_a", "gbuffers:gbuffers", "final", "composited:x"};
        long[] deltas = {100L, 50L, 10L, 30L, 5L, 20L, 7L, 3L};
        for (int i = 0; i < labels.length; i++) {
            PackFrameExecutor.mergeStageTiming(reference, labels[i], deltas[i]);
            PackFrameExecutor.mergeStageTiming(sums, labels[i], deltas[i]);
        }
        Map<String, Long> published = new LinkedHashMap<>();
        sums.putAllInto(published);
        assertEquals(reference, published);
        assertEquals(150L, sums.getOrDefault("shadow", -1L));
        assertEquals(40L, sums.getOrDefault("composite", -1L));
        assertEquals(-1L, sums.getOrDefault("missing", -1L));
        assertTrue(sums.containsKey("gbuffers"));
        assertFalse(sums.containsKey("missing"));
    }

    @Test
    void primitiveSumsClearAndReuseAcrossHarvests() {
        PackFrameExecutor.StageTimingSums sums = new PackFrameExecutor.StageTimingSums();
        sums.put("shadow", 0L);
        assertEquals(Long.valueOf(0L), sums.get("shadow"));
        sums.clear();
        assertEquals(0, sums.size());
        assertFalse(sums.containsKey("shadow"));
        PackFrameExecutor.mergeStageTiming(sums, "shadow", 25L);
        assertEquals(25L, sums.getOrDefault("shadow", -1L));
        assertThrows(NullPointerException.class,
                () -> PackFrameExecutor.mergeStageTiming(sums, null, 1L));
        assertThrows(NullPointerException.class,
                () -> PackFrameExecutor.mergeStageTiming(
                        (PackFrameExecutor.StageTimingSums) null, "shadow", 1L));
    }

    @Test
    void timingLabelIsResolvedOncePerPass() {
        CompositePass pass = new CompositePass("composite7", null,
                List.of(), List.of(), BarrierSpec.NONE, List.of());
        String first = PackFrameExecutor.timingLabel(pass);
        assertEquals("composite:composite7", first);
        assertSame(first, PackFrameExecutor.timingLabel(pass),
                "repeated harvests of the same pass reuse the resolved label instance");
    }

    @Test
    void convertedSeatsHaveNoAllocatingShapes() throws IOException {
        String src = source();
        assertFalse(src.contains("Map<String, Long> timingSumsScratch"),
                "the per-frame scratch must not be a cleared Map (rank 1)");
        assertFalse(src.contains("stageTimingsNanos.keySet().removeIf"),
                "stale prefixed sub-spans are removed via tracked labels (rank 21)");
        assertFalse(src.contains("new String[] {\"deferred\", \"composite\", \"final\"}"),
                "the fullscreen total uses explicit lookups, not a per-frame array (rank 20)");
        assertTrue(src.contains("class StageTimingSums"));
        assertTrue(src.contains("sums.putAllInto(stageTimingsNanos)"));
        assertTrue(src.contains("TIMING_LABEL_CACHE"));
    }
}
