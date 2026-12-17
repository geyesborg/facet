package org.soutalab.facet.vulkan.terrain.lane1;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.shader.TerrainPassKind;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Contract tests for {@link TerrainWorkerPacket#adoptingPushConstants}: the adopting
 * factory takes ownership of a caller-created push-constants array without cloning it,
 * while every other array keeps the packet's defensive-copy semantics. Device-free:
 * the packet is a pure value holder, so these tests execute the production
 * construction paths and judge by the packet's accessor values.
 */
final class TerrainWorkerPacketPushConstantsContractTest {

    private static TerrainWorkerPacket adopting(byte[] push, int[] packed, int draws) {
        return TerrainWorkerPacket.adoptingPushConstants(
                10L, 1, 0, TerrainPassKind.MAIN_SOLID,
                44, 126, false,
                0, 0, 1280, 720, false, 1, false,
                100L, 200L, 300L, 400L, 500L, 600L, 0, 700L, 0,
                push, packed, draws, 123L);
    }

    private static TerrainWorkerPacket defensive(byte[] push, int[] packed, int draws) {
        return new TerrainWorkerPacket(
                10L, 1, 0, TerrainPassKind.MAIN_SOLID,
                44, 126, false,
                0, 0, 1280, 720, false, 1, false,
                100L, 200L, 300L, 400L, 500L, 600L, 0, 700L, 0,
                push, packed, draws, 123L);
    }

    @Test
    void adoptingFactoryPreservesPushConstantBytes() {
        byte[] push = new byte[128];
        for (int i = 0; i < push.length; i++) {
            push[i] = (byte) (i * 3 + 1);
        }
        TerrainWorkerPacket pkt = adopting(push, new int[] {36, 0, 7, 0}, 1);
        assertEquals(128, pkt.pushConstantsLength());
        byte[] copied = new byte[128];
        pkt.copyPushConstantsTo(copied);
        for (int i = 0; i < push.length; i++) {
            assertEquals(push[i], copied[i], "push constant byte " + i);
            assertEquals(push[i], pkt.pushConstantByte(i), "push constant byte " + i);
        }
    }

    @Test
    void adoptingFactoryDoesNotCopyPushConstants() {
        byte[] push = new byte[] {1, 2, 3, 4};
        TerrainWorkerPacket pkt = adopting(push, new int[] {36, 0, 7, 0}, 1);
        // Adoption means the packet holds the caller's array itself: a later
        // caller-side write is visible through the packet. This pins the
        // ownership-transfer contract (callers must not reuse the array).
        push[0] = 99;
        assertEquals(99, pkt.pushConstantByte(0));
    }

    @Test
    void publicConstructorStillClonesPushConstants() {
        byte[] push = new byte[] {1, 2, 3, 4};
        TerrainWorkerPacket pkt = defensive(push, new int[] {36, 0, 7, 0}, 1);
        push[0] = 99;
        assertEquals(1, pkt.pushConstantByte(0));
    }

    @Test
    void adoptingFactoryStillCopiesPackedCommands() {
        int[] packed = new int[] {36, 0, 7, 0, 24, 6, 8, 1};
        TerrainWorkerPacket pkt = adopting(new byte[] {1, 2, 3, 4}, packed, 2);
        // The packed-commands scratch is reused by callers, so adoption must
        // not extend to it.
        packed[0] = 999;
        assertEquals(36, pkt.packedInt(0));
        assertEquals(8, pkt.packedLength());
        assertEquals(2, pkt.commandCount);
    }

    @Test
    void adoptingFactoryHandlesNullPushConstants() {
        TerrainWorkerPacket pkt = adopting(null, new int[] {36, 0, 7, 0}, 1);
        assertEquals(0, pkt.pushConstantsLength());
    }
}
