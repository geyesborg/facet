package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Audit #431: {@code VulkanBuffer.ensureCapacity}'s copy-failure recovery opened with an
 * unguarded {@code check(vkQueueWaitIdle(...))}. When the wait itself failed - device lost
 * is the realistic case, and the copy failure that leads here is often the same loss - the
 * check threw out of the catch, so the replacement buffer was never destroyed, its slab
 * range never released, the handle/allocation/size rollback never ran, and the original
 * error was masked by the wait's.
 * <p>
 * The pinned shape: the drain is guarded and its failure is suppressed onto the original
 * error; the destroy and the slab release run unconditionally after it (their own failure
 * is suppressed too); the rollback sits in a finally; and the original error is always the
 * one rethrown. The path needs a device to run, so it is pinned as a source contract over
 * the catch, the same shape as the other lifetime contract tests.
 */
class VulkanBufferGrowRecoveryContractTest {

    @Test
    void theDrainIsGuardedAndItsFailureIsSuppressed() throws IOException {
        String recovery = recoveryRegion();
        int guard = recovery.indexOf("try {");
        int drain = recovery.indexOf(
                "check(vkQueueWaitIdle(this.context.queue()), \"vkQueueWaitIdle(buffer growth)\");");
        assertTrue(drain >= 0, "the recovery still drains the queue before destroying");
        assertTrue(guard >= 0 && guard < drain,
                "the drain sits inside a guard: its failure cannot escape the catch");
        assertTrue(recovery.contains("error.addSuppressed(waitFailure)"),
                "a failed drain is suppressed onto the original error, never thrown in its place");
    }

    @Test
    void theCleanupRunsAfterTheGuardedDrain() throws IOException {
        String recovery = recoveryRegion();
        int suppressed = recovery.indexOf("error.addSuppressed(waitFailure)");
        int destroy = recovery.indexOf("vkDestroyBuffer(this.context.device(), this.handle, null);");
        assertTrue(destroy > suppressed,
                "the replacement buffer is destroyed after the guarded drain, not gated on it");
        int release = recovery.indexOf("this.allocation.owner().release(this.allocation,");
        assertTrue(release > destroy,
                "the replacement's slab range is released with the destroy");
        assertTrue(recovery.contains("error.addSuppressed(cleanupFailure)"),
                "a cleanup failure is suppressed too: it cannot mask the original error either");
    }

    @Test
    void theRollbackIsInAFinallyAndTheOriginalErrorIsRethrown() throws IOException {
        String recovery = recoveryRegion();
        int finallyBlock = recovery.indexOf("} finally {");
        int handle = recovery.indexOf("this.handle = oldHandle;");
        int allocation = recovery.indexOf("this.allocation = oldAllocation;");
        int size = recovery.indexOf("this.size = oldSize;");
        assertTrue(finallyBlock >= 0 && handle > finallyBlock && allocation > finallyBlock
                        && size > finallyBlock,
                "handle, allocation and size roll back to the old objects in a finally: "
                        + "no cleanup outcome can leave the object pointing at the undefined buffer");
        int rethrow = recovery.indexOf("throw error;", size);
        assertTrue(rethrow > size,
                "the original error is rethrown after the rollback, unmasked");
    }

    /**
     * The recovery region: from the comment that opens the copy-failure catch to the end of
     * {@code ensureCapacity}. The earlier create-failure catch in the same method rolls back
     * too, so the region is anchored on this catch's own comment to scope the pins to it.
     */
    private static String recoveryRegion() throws IOException {
        String source = Files.readString(findRepoFile(
                "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanBuffer.java"));
        int start = source.indexOf("The contents were not copied");
        assertTrue(start >= 0, "the copy-failure recovery is present");
        int end = source.indexOf("facet$retireSlabBuffer(oldHandle", start);
        assertTrue(end > start, "ensureCapacity's success tail follows the recovery");
        return source.substring(start, end);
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
        throw new IllegalStateException("cannot locate " + repoRelative + " from " + Paths.get("").toAbsolutePath());
    }
}
