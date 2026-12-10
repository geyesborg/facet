package org.soutalab.facet.vulkan.terrain.lane1;

import org.junit.jupiter.api.Test;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class VanillaHiZAdaptiveGateTest {

    @Test
    void highYieldStaysActiveEveryFrame() {
        VanillaHiZAdaptiveGate gate = new VanillaHiZAdaptiveGate();
        for (int i = 0; i < 200; i++) {
            assertTrue(gate.shouldBuild(), "high-yield vanilla scene must build Hi-Z every frame");
            gate.onVanillaHiZDrain(VanillaHiZAdaptiveGate.MIN_OCCLUDED_SECTIONS);
        }
        assertTrue(gate.isActive());
        assertEquals(0L, gate.buildsSkipped());
    }

    @Test
    void lowYieldBacksOffThenProbesAndReBacksOff() {
        VanillaHiZAdaptiveGate gate = new VanillaHiZAdaptiveGate();
        for (int i = 0; i < VanillaHiZAdaptiveGate.LOW_YIELD_STREAK_TO_BACKOFF; i++) {
            assertTrue(gate.shouldBuild());
            gate.onVanillaHiZDrain(0);
        }
        assertTrue(gate.isBackedOff());

        // Backoff skips exactly BACKOFF_FRAMES builds, then allows 1 probe build
        for (int i = 0; i < VanillaHiZAdaptiveGate.BACKOFF_FRAMES; i++) {
            assertFalse(gate.shouldBuild(), "backoff frame " + i + " should skip Hi-Z build");
        }
        assertTrue(gate.shouldBuild(), "frame after backoff must issue a single probe build");
        // While waiting for probe drain, do not build extra pyramids
        assertFalse(gate.shouldBuild(), "probe wait must not build a second pyramid");

        // Probe drain returns low yield -> back to BACKOFF for another BACKOFF_FRAMES
        gate.onVanillaHiZDrain(5);
        assertTrue(gate.isBackedOff());
        assertFalse(gate.shouldBuild());
    }

    @Test
    void probeWithHighOcclusionImmediatelyReActivates() {
        VanillaHiZAdaptiveGate gate = new VanillaHiZAdaptiveGate();
        for (int i = 0; i < VanillaHiZAdaptiveGate.LOW_YIELD_STREAK_TO_BACKOFF; i++) {
            assertTrue(gate.shouldBuild());
            gate.onVanillaHiZDrain(0);
        }
        for (int i = 0; i < VanillaHiZAdaptiveGate.BACKOFF_FRAMES; i++) {
            assertFalse(gate.shouldBuild());
        }
        assertTrue(gate.shouldBuild(), "probe build");
        assertFalse(gate.shouldBuild(), "probe wait");

        // Player enters cave / behind mountain: probe occludes >= MIN_OCCLUDED_SECTIONS
        gate.onVanillaHiZDrain(VanillaHiZAdaptiveGate.MIN_OCCLUDED_SECTIONS + 10);
        assertTrue(gate.isActive());
        assertTrue(gate.shouldBuild());
        assertTrue(gate.shouldBuild());
    }

    @Test
    void countGpuOccludedBitsMatchesBitByBit() {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment seg = arena.allocate(16L);
            // Word 0: all visible (-1)
            seg.set(ValueLayout.JAVA_INT, 0L, -1);
            // Word 1: 3 bits clear (occluded) at positions 0, 5, 31
            int w1 = ~(1 | (1 << 5) | (1 << 31));
            seg.set(ValueLayout.JAVA_INT, 4L, w1);
            // Word 2 (partial, 5 valid bits): bits 1 and 4 clear (occluded); upper unused bits are 0 and must be ignored
            int w2 = (1 << 0) | (1 << 2) | (1 << 3);
            seg.set(ValueLayout.JAVA_INT, 8L, w2);

            assertEquals(0, OcclusionCullManager.countGpuOccludedBits(seg, 32));
            assertEquals(3, OcclusionCullManager.countGpuOccludedBits(seg, 64));
            assertEquals(5, OcclusionCullManager.countGpuOccludedBits(seg, 69));
        }
    }

    @Test
    void packHiZBuildPathIsUntouched() throws Exception {
        Path path = Path.of("src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java");
        if (!Files.exists(path)) {
            path = Path.of("facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java");
        }
        String src = Files.readString(path);
        int packIdx = src.indexOf("public synchronized boolean recordPackHiZBuild(");
        assertTrue(packIdx > 0);
        String packMethod = src.substring(packIdx, src.indexOf("private LongConsumer recordHiZBuildCore(", packIdx));
        assertFalse(packMethod.contains("vanillaHiZGate"),
                "shaderpack Hi-Z build path must never consult the vanilla adaptive gate");
    }

    @Test
    void vanillaHiZReadsDepthInDepthStencilReadOnlyOptimal() throws Exception {
        Path path = Path.of("src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java");
        if (!Files.exists(path)) {
            path = Path.of("facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java");
        }
        String src = Files.readString(path);
        int coreIdx = src.indexOf("private LongConsumer recordHiZBuildCore(");
        assertTrue(coreIdx > 0);
        String core = src.substring(coreIdx, coreIdx + 1200);
        assertTrue(core.contains("VK10.VK_IMAGE_LAYOUT_DEPTH_STENCIL_READ_ONLY_OPTIMAL"),
                "vanilla Hi-Z seed must sample depth in DEPTH_STENCIL_READ_ONLY_OPTIMAL, not GENERAL");
    }
}
