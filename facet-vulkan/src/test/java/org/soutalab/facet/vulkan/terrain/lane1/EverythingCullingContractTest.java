package org.soutalab.facet.vulkan.terrain.lane1;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.vulkan.shader.ModShaderCompiler;

import java.io.IOException;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract & unit tests for Everything Culling Steps 1-3 (ledger R-19 / R-173):
 * shared Hi-Z pyramid barrier narrowing, CULL_COMPUTE Hi-Z + visibility bitset,
 * OCCLUSION_BOX_COMPUTE batch Lane 2 AABB culling, and OcclusionCullManager
 * zero-stall hysteresis / velocity padding / exemptions / guard reset.
 */
class EverythingCullingContractTest {

    private static Path findRepoFile(String repoRelative) {
        Path direct = Paths.get(repoRelative);
        if (Files.exists(direct)) {
            return direct;
        }
        Path fromModule = Paths.get("..").resolve(repoRelative);
        if (Files.exists(fromModule)) {
            return fromModule;
        }
        throw new IllegalStateException("cannot locate " + repoRelative);
    }

    private static String read(String repoRelative) throws IOException {
        return Files.readString(findRepoFile(repoRelative));
    }

    private static MemorySegment directSegment(int bytes) {
        return MemorySegment.ofBuffer(ByteBuffer.allocateDirect(bytes).order(ByteOrder.LITTLE_ENDIAN));
    }

    @Test
    void cullAndBoxShadersCompileToSpirV() {
        byte[] cullSpirV = ModShaderCompiler.compileCompute(Lane1Shaders.CULL_COMPUTE);
        assertTrue(cullSpirV.length > 0 && (cullSpirV.length % 4) == 0,
                "CULL_COMPUTE with Hi-Z UBO and VisibleBits SSBO must compile to valid SPIR-V");
        byte[] boxSpirV = ModShaderCompiler.compileCompute(Lane1Shaders.OCCLUSION_BOX_COMPUTE);
        assertTrue(boxSpirV.length > 0 && (boxSpirV.length % 4) == 0,
                "OCCLUSION_BOX_COMPUTE must compile to valid SPIR-V");
    }

    @Test
    void sectionHysteresisAndProximityExemption() {
        OcclusionCullManager mgr = new OcclusionCullManager();
        mgr.onFrameBegin(1L, true, false, 0.0, 64.0, 0.0);

        long[] keys = new long[40];
        for (int i = 0; i < 40; i++) {
            keys[i] = OcclusionCullManager.sectionKey(100 + i, 4, 0);
        }
        keys[0] = OcclusionCullManager.sectionKey(0, 4, 0);   // camera section (exempt)
        keys[1] = OcclusionCullManager.sectionKey(1, 4, 1);   // adjacent section (exempt)
        keys[35] = OcclusionCullManager.sectionKey(10, 4, 0); // distant section in word 1 (unique)

        // All bits 0 = occluded on GPU.
        MemorySegment bits = directSegment(64);
        mgr.drainSectionVisibility(bits, keys, 40);
        // After 1 occluded verdict (< OCCLUDE_HYSTERESIS=2), still visible.
        assertTrue(mgr.isSectionVisible(10, 4, 0));

        // Second consecutive occluded verdict culls distant section, but camera-adjacent stays visible.
        mgr.drainSectionVisibility(bits, keys, 40);
        assertFalse(mgr.isSectionVisible(10, 4, 0));
        assertTrue(mgr.isSectionVisible(0, 4, 0), "camera section must never be occluded");
        assertTrue(mgr.isSectionVisible(1, 4, 1), "adjacent section must never be occluded");

        // Single visible bit (bit 35 = word 1, bit 3) immediately resets occlusion streak.
        bits.set(ValueLayout.JAVA_INT, 4L, 1 << (35 & 31));
        mgr.drainSectionVisibility(bits, keys, 40);
        assertTrue(mgr.isSectionVisible(10, 4, 0));
    }

    @Test
    void boxVelocityPaddingExemptionsStaggeringAndGuardReset() {
        OcclusionCullManager mgr = new OcclusionCullManager();
        mgr.onFrameBegin(1L, true, false, 0.0, 64.0, 0.0);

        // Near-camera box (<= 6 blocks) is exempt and not queued.
        assertTrue(mgr.queryBoxVisible(10L, 2.0, 64.0, 0.0, 3.0, 66.0, 1.0, 0.0, 0.0, 0.0));
        assertEquals(0, mgr.pendingBoxCount());

        // Huge box (> 32 blocks) and infinite box are exempt and not queued.
        assertTrue(mgr.queryBoxVisible(11L, 30.0, 64.0, 0.0, 70.0, 66.0, 1.0, 0.0, 0.0, 0.0));
        assertTrue(mgr.queryBoxVisible(12L, Double.NEGATIVE_INFINITY, 0.0, 0.0, Double.POSITIVE_INFINITY, 1.0, 1.0, 0.0, 0.0, 0.0));
        assertEquals(0, mgr.pendingBoxCount());

        // Distant moving entity is queued with velocity padding: 0.5 + 1.0 * 3.0 = 3.5 blocks.
        long entityKey = 42L;
        assertTrue(mgr.queryBoxVisible(entityKey, 20.0, 64.0, 0.0, 21.0, 66.0, 1.0, 1.0, 0.0, 0.0));
        assertEquals(1, mgr.pendingBoxCount());

        MemorySegment dstBoxes = directSegment(OcclusionCullManager.BOX_RECORD_BYTES * 4);
        long[] slotKeys = new long[4];
        int staged = mgr.stageBoxQueries(dstBoxes, slotKeys, 10.0, 60.0, 0.0);
        assertEquals(1, staged);
        assertEquals(entityKey, slotKeys[0]);
        // minX = 20 - 3.5 - prevCamX(10) = 6.5; maxX = 21 + 3.5 - 10 = 14.5
        assertEquals(6.5f, dstBoxes.get(ValueLayout.JAVA_FLOAT, 0L), 1e-4f);
        assertEquals(14.5f, dstBoxes.get(ValueLayout.JAVA_FLOAT, 16L), 1e-4f);

        // Two occluded verdicts cull the entity.
        MemorySegment bits = directSegment(16);
        mgr.drainBoxVisibility(bits, slotKeys, 1);
        assertTrue(mgr.queryBoxVisible(entityKey, 20.0, 64.0, 0.0, 21.0, 66.0, 1.0, 0.0, 0.0, 0.0));
        mgr.stageBoxQueries(dstBoxes, slotKeys, 0.0, 64.0, 0.0);
        mgr.drainBoxVisibility(bits, slotKeys, 1);

        // Temporal staggering: frame 2 (2 ^ 42 is even -> enqueues), frame 3 (3 ^ 42 is odd -> skips enqueue).
        mgr.onFrameBegin(2L, true, false, 0.0, 64.0, 0.0);
        assertFalse(mgr.queryBoxVisible(entityKey, 20.0, 64.0, 0.0, 21.0, 66.0, 1.0, 0.0, 0.0, 0.0));
        assertEquals(1, mgr.pendingBoxCount());
        mgr.stageBoxQueries(dstBoxes, slotKeys, 0.0, 64.0, 0.0);

        mgr.onFrameBegin(3L, true, false, 0.0, 64.0, 0.0);
        assertFalse(mgr.queryBoxVisible(entityKey, 20.0, 64.0, 0.0, 21.0, 66.0, 1.0, 0.0, 0.0, 0.0));
        assertEquals(0, mgr.pendingBoxCount(), "occluded box staggers re-tests on odd parity frames");

        // Camera guard (hiZGuarded = true) immediately resets all occlusion state.
        mgr.onFrameBegin(4L, true, true, 0.0, 64.0, 0.0);
        assertFalse(mgr.isOcclusionActive());
        assertTrue(mgr.queryBoxVisible(entityKey, 20.0, 64.0, 0.0, 21.0, 66.0, 1.0, 0.0, 0.0, 0.0));
    }

    @Test
    void removeSectionAndTtlPrunePreventStaleStateLeak() {
        OcclusionCullManager mgr = new OcclusionCullManager();
        mgr.onFrameBegin(1L, true, false, 0.0, 64.0, 0.0);

        long[] secKeys = new long[] { OcclusionCullManager.sectionKey(10, 4, 0) };
        MemorySegment zeroBits = directSegment(16);
        mgr.drainSectionVisibility(zeroBits, secKeys, 1);
        mgr.drainSectionVisibility(zeroBits, secKeys, 1);
        assertFalse(mgr.isSectionVisible(10, 4, 0));

        mgr.removeSection(10, 4, 0);
        assertTrue(mgr.isSectionVisible(10, 4, 0), "removed section must clear occlusion streak");

        long staleKey = 99L;
        mgr.queryBoxVisible(staleKey, 20.0, 64.0, 0.0, 21.0, 66.0, 1.0, 0.0, 0.0, 0.0);
        long[] boxKeys = new long[] { staleKey };
        MemorySegment dstBoxes = directSegment(OcclusionCullManager.BOX_RECORD_BYTES);
        mgr.stageBoxQueries(dstBoxes, boxKeys, 0.0, 64.0, 0.0);
        mgr.drainBoxVisibility(zeroBits, boxKeys, 1);
        mgr.drainBoxVisibility(zeroBits, boxKeys, 1);
        assertFalse(mgr.queryBoxVisible(staleKey, 20.0, 64.0, 0.0, 21.0, 66.0, 1.0, 0.0, 0.0, 0.0));

        // Advance past BOX_TTL_FRAMES (128) on a PRUNE_INTERVAL_FRAMES (64) boundary without touching staleKey.
        mgr.onFrameBegin(192L, true, false, 0.0, 64.0, 0.0);
        assertTrue(mgr.queryBoxVisible(staleKey, 20.0, 64.0, 0.0, 21.0, 66.0, 1.0, 0.0, 0.0, 0.0),
                "stale entity/TE key must be pruned after TTL so reused IDs never stay occluded");
    }

    @Test
    void sameFrameDuplicateQueriesDoNotDoubleEnqueueOrBreakHysteresis() {
        OcclusionCullManager mgr = new OcclusionCullManager();
        mgr.onFrameBegin(10L, true, false, 0.0, 64.0, 0.0);
        long key = 999L;
        // Simulate pass 0 and pass 1 querying the same entity/TE in the same frame.
        assertTrue(mgr.queryBoxVisible(key, 20.0, 64.0, 0.0, 21.0, 66.0, 1.0, 0.0, 0.0, 0.0));
        assertTrue(mgr.queryBoxVisible(key, 20.0, 64.0, 0.0, 21.0, 66.0, 1.0, 0.0, 0.0, 0.0));

        long[] boxKeys = new long[4];
        MemorySegment dstBoxes = directSegment(OcclusionCullManager.BOX_RECORD_BYTES * 4);
        int staged = mgr.stageBoxQueries(dstBoxes, boxKeys, 0.0, 64.0, 0.0);
        assertEquals(1, staged, "same-frame duplicate query must enqueue at most once");

        // A single occluded verdict must NOT reach OCCLUDE_HYSTERESIS (2).
        MemorySegment zeroBits = directSegment((int) OcclusionCullManager.BOX_BITS_BYTES);
        mgr.drainBoxVisibility(zeroBits, boxKeys, staged);
        mgr.onFrameBegin(11L, true, false, 0.0, 64.0, 0.0);
        assertTrue(mgr.queryBoxVisible(key, 20.0, 64.0, 0.0, 21.0, 66.0, 1.0, 0.0, 0.0, 0.0),
                "one occluded frame must keep object visible under 2-frame hysteresis");
    }

    @Test
    void hiZBarriersAreNarrowedAndFrontendAndDriverAreWired() throws IOException {
        String shaders = read(
                "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1Shaders.java");
        assertTrue(shaders.contains("atomicAnd(visibleBits[slot >> 5u], ~(1u << (slot & 31u)));"),
                "only Hi-Z-occluded sections clear their bit in pre-filled visibleBits");

        String frontend = read(
                "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java");
        int hiZStart = frontend.indexOf("public synchronized void recordHiZBuild");
        assertTrue(hiZStart >= 0);
        String hiZBody = frontend.substring(hiZStart, Math.min(frontend.length(), hiZStart + 2800));
        assertFalse(hiZBody.contains("VK_PIPELINE_STAGE_ALL_COMMANDS_BIT"),
                "recordHiZBuild must not stall ALL_COMMANDS");
        assertFalse(hiZBody.contains("VK_ACCESS_MEMORY_WRITE_BIT"),
                "recordHiZBuild must use narrow depth/shader access masks instead of MEMORY_WRITE");
        assertTrue(hiZBody.contains("VK_PIPELINE_STAGE_LATE_FRAGMENT_TESTS_BIT"),
                "recordHiZBuild must synchronize specifically against depth attachment writes");
        assertTrue(hiZBody.contains("VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT"),
                "recordHiZBuild exit barrier must cover subsequent fragment depth reads");

        int packMainStart = frontend.indexOf("private synchronized void recordMainCullDispatchFromWorld");
        assertTrue(packMainStart >= 0);
        String packMainBody = frontend.substring(packMainStart, Math.min(frontend.length(), packMainStart + 1000));
        assertTrue(packMainBody.contains("this.occlusionManager.clearWorld()"),
                "pack main cull path must reset occlusionManager so Pack-OFF -> Pack-ON never leaks state");

        assertTrue(frontend.contains("cullHiZParams") && frontend.contains("cullVisibleBits")
                && frontend.contains("boxCullProgram") && frontend.contains("occlusionManager"));

        String driver = read(
                "forge122/src/main/java/org/soutalab/facet/forge/terrain/FacetTerrainDriver.java");
        assertTrue(driver.contains("facet$isSectionOcclusionVisible"),
                "FacetTerrainDriver must wire coarse section occlusion skip");
        assertTrue(driver.contains("facet$queryBoxOcclusionVisible"),
                "FacetTerrainDriver must wire fine Lane 2 AABB occlusion query");
    }

    @Test
    void packAndVanillaHiZBuildsOwnSeparateDescriptorBanks() throws IOException {
        // F-2 (PR #469 leg, RX BSL): the pack build (depthtex0) and the vanilla
        // build (frame depth) record into the same command buffer in one frame.
        // Sharing one per-slot descriptor bank let the second build's
        // vkUpdateDescriptorSets rewrite the level + SPD sets the first build
        // had already bound to that still-recording buffer, invalidating it
        // (VUID-vkEndCommandBuffer-commandBuffer-00059, 8 sets per buffer).
        String frontend = read(
                "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java");
        assertTrue(frontend.contains("packHiZSlots"),
                "the pack Hi-Z source must own a binding bank separate from hiZSlots");
        assertTrue(frontend.contains("2 * FRAME_SLOTS * MAX_HIZ_LEVELS")
                        && frontend.contains("2 * FRAME_SLOTS,"),
                "both Hi-Z programs must allocate two banks of descriptor sets");
        assertTrue(frontend.contains("(setBank * FRAME_SLOTS + slot) * MAX_HIZ_LEVELS + level")
                        && frontend.contains("hiZSpdProgram.sets[setBank * FRAME_SLOTS + slot]"),
                "descriptor writes and binds must index the caller's bank");
        int packStart = frontend.indexOf("public synchronized void recordPackHiZBuild");
        assertTrue(packStart >= 0);
        String packBody = frontend.substring(packStart,
                Math.min(frontend.length(), packStart + 900));
        assertTrue(packBody.contains("frameSlot, true"),
                "recordPackHiZBuild must select the pack bank");
    }
}
