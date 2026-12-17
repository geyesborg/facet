package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * Contract for the #1822 prewarm key memo: a repeated resolve for the same
 * pass with the same output-list instance, state-spec flag and bucket
 * returns the identical keyed shape without recomputing, the produced key
 * string matches the unmemoized prewarm form exactly (including the state
 * bucket suffix), and any change of bucket, flag or output-list instance
 * recomputes. Executes the production memo with a counting shape lookup;
 * no device is used.
 */
class PrewarmPipelineKeyMemoContractTest {

    private static PrewarmPipelineKeyMemo memo(AtomicInteger computations) {
        return new PrewarmPipelineKeyMemo(outputs -> {
            computations.incrementAndGet();
            return new PackAttachments.FormatShape(List.of(43, 44), 49);
        });
    }

    @Test
    void keyMatchesTheUnmemoizedPrewarmForm() {
        AtomicInteger computations = new AtomicInteger();
        PrewarmPipelineKeyMemo memo = memo(computations);
        List<String> outputs = List.of("colour", "depth");

        PrewarmPipelineKeyMemo.KeyedShape plain = memo.resolve("begin", outputs, false, 0);
        assertEquals("begin@[43, 44]/49", plain.cacheKey());
        assertEquals(List.of(43, 44), plain.shape().colorFormats());
        assertEquals(49, plain.shape().depthFormat());

        PrewarmPipelineKeyMemo.KeyedShape bucketed = memo.resolve("composite", outputs, true, 3);
        assertEquals("composite@[43, 44]/49#state3", bucketed.cacheKey());
    }

    @Test
    void repeatResolveWithSameInputsDoesNotRecompute() {
        AtomicInteger computations = new AtomicInteger();
        PrewarmPipelineKeyMemo memo = memo(computations);
        List<String> outputs = List.of("colour", "depth");

        PrewarmPipelineKeyMemo.KeyedShape first = memo.resolve("prepare", outputs, true, 1);
        PrewarmPipelineKeyMemo.KeyedShape second = memo.resolve("prepare", outputs, true, 1);

        assertSame(first, second);
        assertEquals(1, computations.get());
    }

    @Test
    void bucketFlagOrOutputInstanceChangeRecomputes() {
        AtomicInteger computations = new AtomicInteger();
        PrewarmPipelineKeyMemo memo = memo(computations);
        List<String> outputs = List.of("colour", "depth");

        memo.resolve("deferred", outputs, true, 1);
        memo.resolve("deferred", outputs, true, 2);
        assertEquals(2, computations.get());
        assertEquals("deferred@[43, 44]/49#state2",
                memo.resolve("deferred", outputs, true, 2).cacheKey());
        assertEquals(2, computations.get());

        memo.resolve("deferred", outputs, false, 2);
        assertEquals(3, computations.get());

        memo.resolve("deferred", List.of("colour", "depth"), false, 2);
        assertEquals(4, computations.get());
    }

    @Test
    void passesAreMemoizedIndependently() {
        AtomicInteger computations = new AtomicInteger();
        PrewarmPipelineKeyMemo memo = memo(computations);
        List<String> outputs = List.of("colour", "depth");

        memo.resolve("begin", outputs, false, 0);
        memo.resolve("prepare", outputs, false, 0);
        memo.resolve("begin", outputs, false, 0);
        memo.resolve("prepare", outputs, false, 0);
        assertEquals(2, computations.get());
    }
}
