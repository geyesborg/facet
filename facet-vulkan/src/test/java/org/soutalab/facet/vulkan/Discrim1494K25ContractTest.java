package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Contract test for the #1494 K25 instrument (PREREG-K25, issue #1494
 * comment 7859979448). Executes the probe's pure decision helpers and the
 * live ring join, and pins: (1) the K25-extended entry text carries the
 * guest program handle, the NDC bounds, the first-vertex colour and the
 * sampler-0 image after the K24 entry, with an unreadable field printed as
 * absent (ndc=none / vcol=none / tex0=0x0) rather than invented; (2) the
 * extended ring text keeps only the entries inside the post-content span;
 * (3) the K25 fields land on the ring entry with the matching ordinal, so
 * the two post-content main quads of windows 338/339 are separable by
 * program, coverage and colour source in one leg run.
 */
class Discrim1494K25ContractTest {

    @Test
    void extendedEntryTextCarriesProgramBoundsColourAndSampler() {
        assertEquals("78686:main:direct:TRIANGLES:idx6:dt=0:blend=0:mask=15:rt=0"
                + ":prog=4242:ndc=[-1.0,-1.0..1.0,1.0]:vcol=0.0,0.0,0.0,1.0:tex0=0x2cf",
                Discrim1494PresentProbe.k25ArmEntryText(78686L, true, false, "TRIANGLES",
                        6, true, false, false, 15, 0, 4242L,
                        new float[] {-1.0f, -1.0f, 1.0f, 1.0f},
                        new float[] {0.0f, 0.0f, 0.0f, 1.0f}, 0x2cfL));
    }

    @Test
    void extendedEntryTextPrintsUnreadableFieldsAsAbsent() {
        assertEquals("78688:main:direct:TRIANGLES:idx6:dt=0:blend=0:mask=15:rt=0"
                + ":prog=4242:ndc=none:vcol=none:tex0=0x0",
                Discrim1494PresentProbe.k25ArmEntryText(78688L, true, false, "TRIANGLES",
                        6, true, false, false, 15, 0, 4242L, null, null, 0L));
    }

    @Test
    void extendedArmsTextKeepsOnlyPostContentOrdinals() {
        long[] ordinals = {150L, 161L, 200L};
        boolean[] main = {true, true, true};
        boolean[] held = {false, false, false};
        String[] topology = {"TRIANGLES", "TRIANGLES", "TRIANGLES"};
        int[] counts = {6, 6, 6};
        boolean[] indexed = {true, true, true};
        boolean[] depthTest = {false, false, false};
        boolean[] blend = {false, false, false};
        int[] masks = {15, 15, 15};
        int[] targets = {0, 0, 0};
        long[] progs = {111L, 222L, 222L};
        float[][] ndcs = {null, new float[] {-1.0f, -1.0f, 1.0f, 1.0f}, null};
        float[][] vcols = {null, new float[] {0.0f, 0.0f, 0.0f, 1.0f},
                new float[] {1.0f, 1.0f, 1.0f, 1.0f}};
        long[] tex0s = {0L, 0L, 0x99L};
        // Floor 160, now 200: ordinal 150 (pre-content) falls out.
        assertEquals("161:main:direct:TRIANGLES:idx6:dt=0:blend=0:mask=15:rt=0"
                + ":prog=222:ndc=[-1.0,-1.0..1.0,1.0]:vcol=0.0,0.0,0.0,1.0:tex0=0x0,"
                + "200:main:direct:TRIANGLES:idx6:dt=0:blend=0:mask=15:rt=0"
                + ":prog=222:ndc=none:vcol=1.0,1.0,1.0,1.0:tex0=0x99",
                Discrim1494PresentProbe.k25ArmsText(ordinals, main, held, topology, counts,
                        indexed, depthTest, blend, masks, targets, progs, ndcs, vcols,
                        tex0s, 3, 160L, 200L));
        assertEquals("NONE", Discrim1494PresentProbe.k25ArmsText(ordinals, main, held,
                topology, counts, indexed, depthTest, blend, masks, targets, progs, ndcs,
                vcols, tex0s, 3, -1L, 200L));
    }

    @Test
    void fieldsLandOnMatchingOrdinal() {
        Discrim1494PresentProbe.applyK24Lane3Draw(25001L, true, "TRIANGLES", 6, true,
                false, false, 15, 0);
        Discrim1494PresentProbe.applyK24Lane3Draw(25002L, true, "TRIANGLES", 6, true,
                false, false, 15, 0);
        Discrim1494PresentProbe.applyK25ArmFields(25002L, 777L,
                new float[] {-0.5f, -0.5f, 0.5f, 0.5f},
                new float[] {0.0f, 0.0f, 0.0f, 1.0f}, 0x1234L);
        // Read back through the live ring: only the entry whose ordinal was
        // filled carries the K25 fields; the other stays absent.
        assertEquals("25001:main:direct:TRIANGLES:idx6:dt=0:blend=0:mask=15:rt=0"
                + ":prog=0:ndc=none:vcol=none:tex0=0x0,"
                + "25002:main:direct:TRIANGLES:idx6:dt=0:blend=0:mask=15:rt=0"
                + ":prog=777:ndc=[-0.5,-0.5..0.5,0.5]:vcol=0.0,0.0,0.0,1.0:tex0=0x1234",
                Discrim1494PresentProbe.k25RingText(25000L, 25002L));
    }
}
