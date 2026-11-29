package org.soutalab.celtium.vulkan.pack;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The Q9-5 creation record's identity pieces: SPIR-V hashes are stable per module
 * content (the cross-attempt matching key for an un-returned call) and generations
 * are strictly increasing (the pair key between an entry and its return).
 */
class PackPipelineCreationLogTest {

    @Test
    void spirvHashIsStablePerContent() {
        int[] words = {0x07230203, 0x00010300, 1, 2, 3, 4};
        assertEquals(PackPipelineCreationLog.spirvHash(words),
                PackPipelineCreationLog.spirvHash(words.clone()));
        assertEquals(16, PackPipelineCreationLog.spirvHash(words).length());
        assertNotEquals(PackPipelineCreationLog.spirvHash(words),
                PackPipelineCreationLog.spirvHash(new int[]{0x07230203, 9, 9, 9}));
        assertEquals("-", PackPipelineCreationLog.spirvHash(null));
    }

    @Test
    void generationsIncrease() {
        long first = PackPipelineCreationLog.nextGeneration();
        long second = PackPipelineCreationLog.nextGeneration();
        assertTrue(second > first);
    }
}
