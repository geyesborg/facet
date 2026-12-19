package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract test for the #1494 K26 instrument (PREREG-K26, registered in
 * night-queue/facet-1494k26-1219/PREREG-K26.md). Executes the probe's pure
 * text forms and the live ring join, and pins: (1) a stack entry carries
 * ordinal, program, stack hash and stack top frame; (2) the stack and
 * tex0Black ring texts keep only the entries inside the post-content span;
 * (3) the per-(prog, stack) rate limit admits the first 4 occurrences in a
 * frame and no more; (4) tex0Black lands on the arm entry with the matching
 * ordinal, with a not-host-readable image recorded as NA plus its reason
 * class rather than an invented count.
 */
class Discrim1494K26ContractTest {

    @Test
    void stackEntryTextCarriesOrdinalProgramHashAndTop() {
        String joined = "com.example.Guest#draw;com.example.Hud#render";
        assertEquals("83730:9:" + Integer.toHexString(joined.hashCode())
                        + ":com.example.Guest#draw",
                Discrim1494PresentProbe.k26StackEntryText(83730L, 9L,
                        Discrim1494PresentProbe.k26StackHash(joined), "com.example.Guest#draw"));
    }

    @Test
    void stacksTextKeepsOnlyPostContentOrdinals() {
        long[] ordinals = {150L, 161L, 200L};
        long[] progs = {9L, 9L, 11L};
        int[] hashes = {111, 222, 333};
        String[] tops = {"a.A#x", "b.B#y", "c.C#z"};
        assertEquals("161:9:" + Integer.toHexString(222) + ":b.B#y,"
                        + "200:11:" + Integer.toHexString(333) + ":c.C#z",
                Discrim1494PresentProbe.k26StacksText(ordinals, progs, hashes, tops,
                        3, 160L, 200L));
        assertEquals("NONE", Discrim1494PresentProbe.k26StacksText(ordinals, progs, hashes,
                tops, 3, -1L, 200L));
    }

    @Test
    void rateLimitAdmitsFirstFourPerPairPerFrame() {
        assertTrue(Discrim1494PresentProbe.k26RateAllows(0));
        assertTrue(Discrim1494PresentProbe.k26RateAllows(3));
        assertFalse(Discrim1494PresentProbe.k26RateAllows(4));
        assertFalse(Discrim1494PresentProbe.k26RateAllows(9));
    }

    @Test
    void tex0BlackTextKeepsOnlyFilledPostContentArms() {
        long[] ordinals = {150L, 161L, 200L};
        String[] values = {"NA:layout", "NA:ownership", null};
        assertEquals("161:tex0Black=NA:ownership",
                Discrim1494PresentProbe.k26Tex0BlackText(ordinals, values, 3, 160L, 200L));
        assertEquals("NONE", Discrim1494PresentProbe.k26Tex0BlackText(ordinals, values,
                3, -1L, 200L));
    }

    @Test
    void fieldsLandOnMatchingOrdinalAndRateLimitAppliesLive() {
        Discrim1494PresentProbe.applyK24Lane3Draw(26001L, true, "TRIANGLES", 6, true,
                false, false, 15, 0);
        Discrim1494PresentProbe.applyK24Lane3Draw(26002L, true, "TRIANGLES", 6, true,
                false, false, 15, 0);
        String[] stack = {"com.example.Guest#draw", "com.example.Hud#render"};
        // Five captures of the same (prog, stack) pair in one frame: the
        // live ring keeps the first four, all on ordinal 26002.
        for (int i = 0; i < 5; i++) {
            Discrim1494PresentProbe.applyK26Arm(26002L, 11L, "NA:ownership", stack, 4242L);
        }
        Discrim1494PresentProbe.applyK26Arm(26001L, 9L, "NA:layout", null, 4242L);
        assertEquals("26001:tex0Black=NA:layout,26002:tex0Black=NA:ownership",
                Discrim1494PresentProbe.k26Tex0BlackRingText(26000L, 26002L));
        String stacks = Discrim1494PresentProbe.k26StacksRingText(26000L, 26002L);
        String entry = "26002:11:" + Integer.toHexString(
                Discrim1494PresentProbe.k26StackHash(String.join(";", stack)))
                + ":com.example.Guest#draw";
        assertEquals(entry + "," + entry + "," + entry + "," + entry, stacks);
    }
}
