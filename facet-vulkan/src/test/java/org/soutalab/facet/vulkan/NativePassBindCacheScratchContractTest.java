package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The #1822 next62 scratch contract for the native pass stage bind cache
 * ({@code Lane2ImmediateRecorder.facet$executeNativePasses}): the per-stage
 * {@code long[6]} bind cache is the recorder's reused
 * {@code nativePassBindCacheScratch}, zero-filled in place through
 * {@code facet$resetNativePassBindCache} at the head of every stage execution,
 * not a fresh {@code long[6]} on every stage.
 * <p>
 * The execution tests drive the production reset against a plain array and judge by
 * the returned state: the same array instance comes back and every slot is zero, so a
 * previous stage's buffer handles never survive into the next stage. That is sound
 * because a fresh array also starts all-zero and zero is never a live buffer handle,
 * so the zeroed scratch is indistinguishable from the fresh array to
 * {@code PassExecutor.executeStage} / {@code VulkanDynamicMesh}; both consume and
 * update the cache synchronously while recording, neither retains it, and no pass
 * execution re-enters {@code facet$executeNativePasses} while an outer stage is
 * using it.
 * <p>
 * One assertion is a source pin, and says so per AGENTS.md: which array the stage
 * execution passes is a wiring shape no device-free execution can observe (the stage
 * execution itself is device-bound), so the shape itself is the contract there. The
 * pin is scoped to the {@code facet$executeNativePasses} body.
 */
class NativePassBindCacheScratchContractTest {

    private static final String RECORDER =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java";

    private static String read(String repoRelative) throws IOException {
        return Files.readString(findRepoFile(repoRelative)).replace("\r\n", "\n");
    }

    private static Path findRepoFile(String repoRelative) {
        Path direct = Paths.get(repoRelative);
        if (Files.exists(direct)) {
            return direct;
        }
        Path fromModule = Paths.get("..").resolve(repoRelative);
        if (Files.exists(fromModule)) {
            return fromModule;
        }
        return direct;
    }

    @Test
    void theResetReturnsTheScratchWithEverySlotZeroed() {
        long[] cache = new long[6];
        Arrays.fill(cache, 0x1122334455667788L);
        long[] reset = Lane2ImmediateRecorder.facet$resetNativePassBindCache(cache);
        assertSame(cache, reset);
        assertArrayEquals(new long[6], reset);
    }

    @Test
    void aSecondResetErasesThePreviousStagesHandles() {
        long[] cache = new long[6];
        Lane2ImmediateRecorder.facet$resetNativePassBindCache(cache);
        cache[0] = 4242L;
        cache[1] = 4343L;
        cache[5] = 4545L;
        long[] reset = Lane2ImmediateRecorder.facet$resetNativePassBindCache(cache);
        assertSame(cache, reset);
        assertArrayEquals(new long[6], reset);
    }

    @Test
    void theStageExecutionResetsItsOwnScratch() throws IOException {
        String recorder = read(RECORDER);
        int at = recorder.indexOf("void facet$executeNativePasses(");
        int end = recorder.indexOf("/** The key of the group before the current one", at);
        assertTrue(at >= 0 && end > at, "the stage execution must be found");
        String body = recorder.substring(at, end);
        assertTrue(body.contains("facet$resetNativePassBindCache(this.nativePassBindCacheScratch)"),
                "the stage execution must reuse the recorder's bind cache scratch");
        assertFalse(body.contains("new long[6]"),
                "the stage execution must not allocate a fresh bind cache");
    }
}
