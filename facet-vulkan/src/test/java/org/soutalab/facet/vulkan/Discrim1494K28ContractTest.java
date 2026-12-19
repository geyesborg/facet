package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Contract test for the #1494 K28 instrument (PREREG-K28): pins (1) the
 * M2 readback value's black/sampled form over ARGB texels and its NA
 * class for a missing readback; (2) the M1 writer classification's
 * in-store method + outside caller form; (3) the M1 writer record lands
 * on the arm entry with the matching ordinal.
 */
class Discrim1494K28ContractTest {

    @Test
    void readbackValueCountsBlackTexels() {
        int[] pixels = {0xFF000000, 0xFF000000, 0xFF102030, 0xFF000000};
        assertEquals("3/4", Discrim1494PresentProbe.k28ReadbackValue(pixels));
    }

    @Test
    void readbackValueRecordsMissingAsNa() {
        assertEquals("NA:no-readback", Discrim1494PresentProbe.k28ReadbackValue(null));
        assertEquals("NA:no-readback", Discrim1494PresentProbe.k28ReadbackValue(new int[0]));
    }

    @Test
    void writerClassNamesViaAndCaller() {
        StackTraceElement[] stack = {
                new StackTraceElement("org.soutalab.facet.vulkan.TextureCaptureStore",
                        "k28WriterClass", "TextureCaptureStore.java", 1),
                new StackTraceElement("org.soutalab.facet.vulkan.TextureCaptureStore",
                        "fileTexImage", "TextureCaptureStore.java", 2),
                new StackTraceElement("org.soutalab.facet.vulkan.VulkanGlTexture",
                        "mirror", "VulkanGlTexture.java", 3)};
        assertEquals("via=fileTexImage@VulkanGlTexture#mirror",
                TextureCaptureStore.k28WriterClass(stack));
    }

    @Test
    void writerLandsOnMatchingOrdinal() {
        Discrim1494PresentProbe.applyK24Lane3Draw(28001L, true, "TRIANGLES", 6, true,
                false, false, 15, 0);
        Discrim1494PresentProbe.applyK28Arm(28001L, "via=fileTexImage@X#y:serial=1:value=0/4:2x2:full");
        assertEquals("28001:writer=via=fileTexImage@X#y:serial=1:value=0/4:2x2:full",
                Discrim1494PresentProbe.k28WriterRingText(28000L, 28001L));
    }
}
