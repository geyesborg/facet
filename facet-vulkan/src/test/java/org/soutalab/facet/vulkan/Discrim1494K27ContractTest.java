package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Contract test for the #1494 K27 instrument (PREREG-K27, registered in
 * night-queue/facet-1494k29-1219/PREREG-K27.md). Executes the probe's pure
 * forms and the live ring join, and pins: (1) the upload sampler counts
 * black texels (RGB all zero) over the sampled texels of a host RGBA8
 * upload; (2) a missing upload reads as the measured NA class, never an
 * invented count; (3) the guest field folds separators out of the mirror
 * source; (4) the call-site capture lands on the arm entry with the
 * matching ordinal and the ring texts keep only post-content entries.
 */
class Discrim1494K27ContractTest {

    @Test
    void uploadValueCountsBlackTexels() {
        // 2x2 RGBA8: three black texels, one white.
        ByteBuffer rgba = ByteBuffer.wrap(new byte[]{
                0, 0, 0, (byte) 255,
                0, 0, 0, (byte) 255,
                0, 0, 0, 0,
                (byte) 255, (byte) 255, (byte) 255, (byte) 255});
        assertEquals("3/4", Discrim1494PresentProbe.k27UploadValue(rgba, 2, 2));
    }

    @Test
    void uploadValueRecordsMissingUploadAsNa() {
        assertEquals("NA:no-upload", Discrim1494PresentProbe.k27UploadValue(null, 4, 4));
        assertEquals("NA:no-upload",
                Discrim1494PresentProbe.k27UploadValue(ByteBuffer.wrap(new byte[0]), 4, 4));
    }

    @Test
    void guestTextFoldsSeparators() {
        assertEquals("17:announced-int[]@512x512",
                Discrim1494PresentProbe.k27GuestText(17, "announced-int[]@512x512"));
        assertEquals("9:published-image@1280x720",
                Discrim1494PresentProbe.k27GuestText(9, "published-image@1280x720"));
        assertEquals("0:no-entry", Discrim1494PresentProbe.k27GuestText(0, null));
    }

    @Test
    void captureLandsOnMatchingOrdinal() {
        Discrim1494PresentProbe.applyK24Lane3Draw(27001L, true, "TRIANGLES", 6, true,
                false, false, 15, 0);
        Discrim1494PresentProbe.applyK24Lane3Draw(27002L, true, "TRIANGLES", 6, true,
                false, false, 15, 0);
        Discrim1494PresentProbe.applyK27Arm(27002L, "0/4096", "17:announced-int[]@512x512");
        Discrim1494PresentProbe.applyK27Arm(27001L, "NA:published-image",
                "9:published-image@1280x720");
        assertEquals("27001:tex0Upload=NA:published-image,27002:tex0Upload=0/4096",
                Discrim1494PresentProbe.k27Tex0UploadRingText(27000L, 27002L));
        assertEquals("27001:tex0Guest=9:published-image@1280x720,"
                        + "27002:tex0Guest=17:announced-int[]@512x512",
                Discrim1494PresentProbe.k27Tex0GuestRingText(27000L, 27002L));
        assertEquals("NONE", Discrim1494PresentProbe.k27Tex0UploadRingText(-1L, 27002L));
    }
}
