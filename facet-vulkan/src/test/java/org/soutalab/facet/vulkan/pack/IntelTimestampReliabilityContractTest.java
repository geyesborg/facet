package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.vulkan.FrameCoordinator;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contracts for Intel Gen9.5 (UHD 630) GPU timestamp reliability and fallback stage attribution:
 * <ul>
 *   <li>36-bit {@code timestampValidBits} masking and wrap-safe tick deltas;</li>
 *   <li>draining every confirmed snapshot per {@code beginFrame} (eliminating {@code tsDrop}
 *       across {@code FRAME_SLOTS=2} wraps) and passing {@code VK_QUERY_RESULT_PARTIAL_BIT};</li>
 *   <li>expanded {@code PackFrameExecutor.MAX_STAGE_QUERIES} so 20-35+ pass packs (BSL /
 *       Complementary) do not silently drop tail composite/final/hiz spans;</li>
 *   <li>zero-overhead-when-unset {@code facet.debug.packSkipStages} A/B stage isolation.</li>
 * </ul>
 */
class IntelTimestampReliabilityContractTest {

    private static String readSource(String relative) throws IOException {
        Path direct = Path.of("src/main/java").resolve(relative);
        if (Files.isRegularFile(direct)) {
            return Files.readString(direct);
        }
        return Files.readString(Path.of("facet-vulkan").resolve(direct));
    }

    @Test
    void timestampMaskHandlesZeroIntel36BitAnd64Bit() {
        assertEquals(0L, FrameCoordinator.timestampMaskForBits(0L));
        assertEquals(0L, FrameCoordinator.timestampMaskForBits(-1L));
        assertEquals(0xF_FFFF_FFFFL, FrameCoordinator.timestampMaskForBits(36L));
        assertEquals(~0L, FrameCoordinator.timestampMaskForBits(64L));
        assertEquals(~0L, FrameCoordinator.timestampMaskForBits(72L));
    }

    @Test
    void timestampDeltaHandles36BitWraparoundDirtyUpperBitsAndBackwardRejection() {
        long mask36 = FrameCoordinator.timestampMaskForBits(36L);
        assertEquals(150L, FrameCoordinator.timestampDeltaTicks(100L, 250L, mask36));
        assertEquals(0x20L, FrameCoordinator.timestampDeltaTicks(0xF_FFFF_FFF0L, 0x10L, mask36),
                "36-bit Intel counter wraparound must yield the positive wrapped delta");
        assertEquals(0x20L, FrameCoordinator.timestampDeltaTicks(
                0xAAAA_0000_0000_0010L, 0x0000_0000_0000_0030L, mask36),
                "dirty upper bits above timestampValidBits must be masked out");
        assertEquals(-1L, FrameCoordinator.timestampDeltaTicks(250L, 100L, mask36),
                "backward timestamps must be rejected");

        long mask64 = FrameCoordinator.timestampMaskForBits(64L);
        assertEquals(500L, FrameCoordinator.timestampDeltaTicks(1000L, 1500L, mask64));
        assertEquals(0x20L, FrameCoordinator.timestampDeltaTicks(-0x10L, 0x10L, mask64),
                "64-bit counter wraparound must yield the positive wrapped delta");
        assertEquals(-1L, FrameCoordinator.timestampDeltaTicks(1500L, 1000L, mask64));
        assertEquals(-1L, FrameCoordinator.timestampDeltaTicks(10L, 20L, 0L));
    }

    @Test
    void frameCoordinatorDrainsAllConfirmedSnapshotsWithPartialBit() throws IOException {
        String fc = readSource("org/soutalab/facet/vulkan/FrameCoordinator.java");
        int bodyStart = fc.indexOf("void updateTimingsBody()");
        int bodyEnd = fc.indexOf("int beginTerrainStatistics(", bodyStart);
        assertTrue(bodyStart >= 0 && bodyEnd > bodyStart, "updateTimingsBody located");
        String body = fc.substring(bodyStart, bodyEnd);

        assertTrue(body.contains("while ((snapshot = this.timingReadback.peekReadable(completedSequence)) != null)"),
                "updateTimingsBody must drain all confirmed snapshots before slot reset");
        assertTrue(body.contains("VK_QUERY_RESULT_PARTIAL_BIT"),
                "vkGetQueryPoolResults must set PARTIAL_BIT so unwritten slots do not poison readback");
        assertTrue(body.contains("timestampDeltaTicks("),
                "timestamp subtraction must use wrap-safe timestampDeltaTicks");
        assertTrue(fc.contains("this.timingReadback.pendingCount() > 0"),
                "beginFrame must drain stranded snapshots even if submissionPending was cleared");
    }

    @Test
    void packExecutorHasSufficientStageQueryCapacityAndValidBitsMasking() throws IOException {
        assertTrue(PackFrameExecutor.MAX_STAGE_QUERIES >= 128,
                "MAX_STAGE_QUERIES must cover 20-35+ pass shader packs without silently dropping tail stages");
        String pfe = readSource("org/soutalab/facet/vulkan/pack/PackFrameExecutor.java");
        int poolStart = pfe.indexOf("private void createTimestampPool()");
        int poolEnd = pfe.indexOf("private int writeTimestamp(", poolStart);
        assertTrue(poolStart >= 0 && poolEnd > poolStart, "createTimestampPool located");
        String poolBody = pfe.substring(poolStart, poolEnd);
        assertTrue(poolBody.contains("timestampValidBits()"),
                "PackFrameExecutor must query timestampValidBits for Intel Gen9.5 masking");
        assertTrue(poolBody.contains("timestampMaskForBits("),
                "PackFrameExecutor must derive timestampMask from timestampValidBits");
    }

    @Test
    void diagnosticSkipStagesParsesAndMatchesStagesLabelsAndPassNames() {
        assertTrue(PackFrameExecutor.parseSkipStages(null).isEmpty());
        assertTrue(PackFrameExecutor.parseSkipStages("  ").isEmpty());

        Set<String> skips = PackFrameExecutor.parseSkipStages("Shadow, composite:composite1 , hiz");
        assertEquals(Set.of("shadow", "composite:composite1", "hiz"), skips);

        assertTrue(PackFrameExecutor.shouldSkipStage(skips, "shadow", "shadow", "shadow"));
        assertTrue(PackFrameExecutor.shouldSkipStage(skips, "composite", "composite:composite1", "composite1"));
        assertFalse(PackFrameExecutor.shouldSkipStage(skips, "composite", "composite:composite2", "composite2"));
        assertTrue(PackFrameExecutor.shouldSkipStage(skips, "hiz", "hiz", "hiz"));
        assertFalse(PackFrameExecutor.shouldSkipStage(skips, "gbuffers", "gbuffers", "gbuffers_terrain"));
        assertFalse(PackFrameExecutor.shouldSkipStage(Set.of(), "shadow", "shadow", "shadow"));
    }
}
