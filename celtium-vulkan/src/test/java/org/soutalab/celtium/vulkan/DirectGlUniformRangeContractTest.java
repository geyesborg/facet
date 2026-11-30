package org.soutalab.celtium.vulkan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

/**
 * Guards the DirectGl sink's uniform-range check against the signed read of a uint32 limit.
 * <p>
 * {@code maxUniformBufferRange} is a uint32. RADV reports 0xFFFFFFFF for it, which a signed Java int reads
 * as -1; held that way, the sink's guard refused every packed block as oversized and every DirectGl draw on
 * an RX 6400 was refused {@code descriptor_exhausted}. Intel's 134217728 stays positive as a signed int,
 * which is why the defect only ever fired on RADV. The sink now holds the limit unsigned, the form the
 * terrain pipeline already used, and this test holds both sides of the guard: a 0xFFFFFFFF limit refuses no
 * real block, and a genuinely small limit still refuses a block past it.
 * <p>
 * This is a contract test, not evidence about rendering: the real-run acceptance is a glprobe run on the
 * RX 6400, registered separately.
 */
class DirectGlUniformRangeContractTest {

    /** The widest packed FFP block the translator can emit (declaration union bound, RADV hunt 2026-11-30). */
    private static final int WIDEST_FFP_BLOCK = 1440;
    /** A large guest block, Lux's scale (about 64 KiB). */
    private static final int LARGE_GUEST_BLOCK = 65_536;

    @Test
    void aLimitOfAllOnesRefusesNoRealBlock() {
        int radvBits = -1; // 0xFFFFFFFF, what LWJGL hands back for RADV's maxUniformBufferRange
        long range = Integer.toUnsignedLong(radvBits);
        assertEquals(4_294_967_295L, range, "the RADV limit is the full uint32 range, not -1");
        assertFalse(VulkanDirectGlSink.uniformBlockExceedsRange(1_280, range),
                "an ordinary packed FFP block passes under the RADV limit");
        assertFalse(VulkanDirectGlSink.uniformBlockExceedsRange(WIDEST_FFP_BLOCK, range),
                "even the widest possible FFP block passes under the RADV limit");
        assertFalse(VulkanDirectGlSink.uniformBlockExceedsRange(LARGE_GUEST_BLOCK, range),
                "a large guest block passes under the RADV limit");
    }

    @Test
    void aPositiveLimitBehavesAsBefore() {
        long intel = Integer.toUnsignedLong(134_217_728);
        assertFalse(VulkanDirectGlSink.uniformBlockExceedsRange(WIDEST_FFP_BLOCK, intel),
                "ordinary blocks pass under the Intel limit, as they did when the read was signed");
        assertFalse(VulkanDirectGlSink.uniformBlockExceedsRange(LARGE_GUEST_BLOCK, intel),
                "a large guest block still passes under the Intel limit");
    }

    @Test
    void aGenuinelySmallLimitStillRefuses() {
        long guaranteedMinimum = 16_384L; // the smallest maxUniformBufferRange Vulkan guarantees
        assertFalse(VulkanDirectGlSink.uniformBlockExceedsRange(16_384, guaranteedMinimum),
                "a block exactly at the limit passes");
        assertTrue(VulkanDirectGlSink.uniformBlockExceedsRange(16_385, guaranteedMinimum),
                "a block one byte past a genuinely small limit is still refused");
        assertTrue(VulkanDirectGlSink.uniformBlockExceedsRange(1_280, 1_024L),
                "an ordinary block is refused by a limit below its size");
    }

    @Test
    void theSinkHoldsTheLimitUnsignedAndGuardsThroughThePredicate() throws IOException {
        String sink = Files.readString(findMain("VulkanDirectGlSink.java"));
        assertTrue(sink.contains("private long maxUniformRange;"),
                "the limit is held in a long, wide enough for the unsigned uint32");
        assertFalse(sink.contains("private int maxUniformRange;"),
                "the signed int field is gone");
        assertTrue(sink.contains("Integer.toUnsignedLong(properties.limits().maxUniformBufferRange())"),
                "the limit is read unsigned at the seat, the terrain pipeline's form");
        assertTrue(sink.contains("uniformBlockExceedsRange(bytes, this.maxUniformRange)"),
                "the snapshot guard goes through the predicate this test pins");
        assertTrue(sink.contains("\"uniform block exceeds maxUniformBufferRange\""),
                "the refusal keeps its reason string, so the census still names the seat");
    }

    private static Path findMain(String name) throws IOException {
        Path dir = Path.of(System.getProperty("user.dir")).toAbsolutePath();
        for (int depth = 0; depth < 4 && dir != null; depth++) {
            Path candidate = dir.resolve("src/main/java/org/soutalab/celtium/vulkan").resolve(name);
            if (Files.isRegularFile(candidate)) {
                return candidate;
            }
            candidate = dir.resolve("celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan").resolve(name);
            if (Files.isRegularFile(candidate)) {
                return candidate;
            }
            dir = dir.getParent();
        }
        throw new IOException("source not found from " + System.getProperty("user.dir") + ": " + name);
    }
}
