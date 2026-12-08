package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The adoption identity rule (item 17): a retired mirror may be re-registered under a re-created GL
 * name only when the name's filed content is the content the mirror already holds, level by level.
 * A resource reload deletes the atlas's name and re-files the same sprites under a new one; the rule
 * is what separates that case (adopt, skip the whole backlog re-application) from a re-file that
 * changed anything at all (build a fresh mirror).
 */
final class MirrorAdoptionContentMatchTest {

    private static long[] mips(long... folds) {
        long[] levels = new long[32];
        java.util.Arrays.fill(levels, Long.MIN_VALUE);
        System.arraycopy(folds, 0, levels, 1, folds.length);
        return levels;
    }

    @Test
    void identicalRefilingAdopts() {
        assertTrue(VulkanTextureRegistry.facet$adoptionContentMatches(
                4242L, 4242L, mips(11L, 22L, 33L), mips(11L, 22L, 33L)));
    }

    @Test
    void noMipContentOnEitherSideAdopts() {
        assertTrue(VulkanTextureRegistry.facet$adoptionContentMatches(
                4242L, 4242L, mips(), mips()));
    }

    @Test
    void changedLevel0Refuses() {
        assertFalse(VulkanTextureRegistry.facet$adoptionContentMatches(
                4242L, 9999L, mips(11L), mips(11L)));
    }

    @Test
    void unnamedLevel0RefusesOnEitherSide() {
        assertFalse(VulkanTextureRegistry.facet$adoptionContentMatches(
                Long.MIN_VALUE, 4242L, mips(), mips()));
        assertFalse(VulkanTextureRegistry.facet$adoptionContentMatches(
                4242L, Long.MIN_VALUE, mips(), mips()));
    }

    @Test
    void changedMipLevelRefuses() {
        assertFalse(VulkanTextureRegistry.facet$adoptionContentMatches(
                4242L, 4242L, mips(11L, 22L), mips(11L, 77L)));
    }

    @Test
    void mipContentOnOnlyOneSideRefuses() {
        assertFalse(VulkanTextureRegistry.facet$adoptionContentMatches(
                4242L, 4242L, mips(11L), mips()));
        assertFalse(VulkanTextureRegistry.facet$adoptionContentMatches(
                4242L, 4242L, mips(), mips(11L)));
    }
}
