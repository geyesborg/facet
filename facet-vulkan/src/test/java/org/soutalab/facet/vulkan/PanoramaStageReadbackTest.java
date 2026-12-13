package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.FacetDebugFlags;

import java.nio.ByteBuffer;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract tests for {@link PanoramaStageReadback} (#1178 / q-facet-v040-1672).
 * Executes the production gate, frame-cap, unsigned RGBA averaging, and log
 * formatter directly without a Vulkan device.
 */
final class PanoramaStageReadbackTest {

    @Test
    void propertyGateDefaultsOffAndHonoursDirectOrProbesProperty() {
        String prevDirect = System.getProperty(PanoramaStageReadback.PROPERTY);
        String prevProbes = System.getProperty(FacetDebugFlags.PROBES_PROPERTY);
        try {
            System.clearProperty(PanoramaStageReadback.PROPERTY);
            System.clearProperty(FacetDebugFlags.PROBES_PROPERTY);
            assertFalse(PanoramaStageReadback.isEnabled());

            System.setProperty(PanoramaStageReadback.PROPERTY, "true");
            assertTrue(PanoramaStageReadback.isEnabled());

            System.setProperty(PanoramaStageReadback.PROPERTY, "false");
            assertFalse(PanoramaStageReadback.isEnabled());

            System.clearProperty(PanoramaStageReadback.PROPERTY);
            System.setProperty(FacetDebugFlags.PROBES_PROPERTY,
                    "other.flag," + PanoramaStageReadback.PROPERTY);
            assertTrue(PanoramaStageReadback.isEnabled());
        } finally {
            restoreProperty(PanoramaStageReadback.PROPERTY, prevDirect);
            restoreProperty(FacetDebugFlags.PROBES_PROPERTY, prevProbes);
        }
    }

    @Test
    void frameLimitDefaultsToEightAndRespectsProbesOverrideAndUnlimited() {
        String prevProbes = System.getProperty(FacetDebugFlags.PROBES_PROPERTY);
        try {
            System.clearProperty(FacetDebugFlags.PROBES_PROPERTY);
            assertEquals(PanoramaStageReadback.DEFAULT_LIMIT, PanoramaStageReadback.frameLimit());
            assertTrue(PanoramaStageReadback.shouldCapture(true, 0, 8));
            assertTrue(PanoramaStageReadback.shouldCapture(true, 7, 8));
            assertFalse(PanoramaStageReadback.shouldCapture(true, 8, 8));
            assertFalse(PanoramaStageReadback.shouldCapture(false, 0, 8));

            // <= 0 means unlimited capture
            assertTrue(PanoramaStageReadback.shouldCapture(true, 1000, 0));
            assertTrue(PanoramaStageReadback.shouldCapture(true, 1000, -1));

            System.setProperty(FacetDebugFlags.PROBES_PROPERTY,
                    PanoramaStageReadback.LIMIT_PROBE + "=3");
            assertEquals(3, PanoramaStageReadback.frameLimit());
        } finally {
            restoreProperty(FacetDebugFlags.PROBES_PROPERTY, prevProbes);
        }
    }

    @Test
    void computeMeanRgbaTreatsBytesAsUnsignedAndHonoursStageOffset() {
        // Two stages of 2 pixels each (8 bytes per stage, 16 bytes total).
        ByteBuffer buf = ByteBuffer.allocate(16);
        // Stage 0 (faces): pixel0=(255, 128, 0, 128), pixel1=(1, 128, 254, 127)
        // Expected means: R=128.0, G=128.0, B=127.0, A=127.5
        buf.put((byte) 0xFF).put((byte) 0x80).put((byte) 0x00).put((byte) 0x80);
        buf.put((byte) 0x01).put((byte) 0x80).put((byte) 0xFE).put((byte) 0x7F);
        // Stage 1 (blur): pixel0=(10, 20, 30, 255), pixel1=(30, 40, 50, 255)
        // Expected means: R=20.0, G=30.0, B=40.0, A=255.0
        buf.put((byte) 10).put((byte) 20).put((byte) 30).put((byte) 255);
        buf.put((byte) 30).put((byte) 40).put((byte) 50).put((byte) 255);
        buf.flip();

        PanoramaStageReadback.MeanRgba faces = PanoramaStageReadback.computeMeanRgba(buf, 0, 2);
        assertEquals(2, faces.pixels());
        assertEquals(128.0, faces.meanR(), 1e-9);
        assertEquals(128.0, faces.meanG(), 1e-9);
        assertEquals(127.0, faces.meanB(), 1e-9);
        assertEquals(127.5, faces.meanA(), 1e-9);
        assertEquals(127.5 / 255.0, faces.normA(), 1e-9);

        PanoramaStageReadback.MeanRgba blur = PanoramaStageReadback.computeMeanRgba(buf, 8, 2);
        assertEquals(20.0, blur.meanR(), 1e-9);
        assertEquals(30.0, blur.meanG(), 1e-9);
        assertEquals(40.0, blur.meanB(), 1e-9);
        assertEquals(255.0, blur.meanA(), 1e-9);
        assertEquals(1.0, blur.normA(), 1e-9);
    }

    @Test
    void computeMeanRgbaRejectsInvalidBounds() {
        ByteBuffer small = ByteBuffer.allocate(4);
        assertThrows(IllegalArgumentException.class,
                () -> PanoramaStageReadback.computeMeanRgba(null, 0, 1));
        assertThrows(IllegalArgumentException.class,
                () -> PanoramaStageReadback.computeMeanRgba(small, 0, 0));
        assertThrows(IllegalArgumentException.class,
                () -> PanoramaStageReadback.computeMeanRgba(small, -1, 1));
        assertThrows(IllegalArgumentException.class,
                () -> PanoramaStageReadback.computeMeanRgba(small, 0, 2));
        assertThrows(IllegalArgumentException.class,
                () -> PanoramaStageReadback.computeMeanRgba(small, 4, 1));
    }

    @Test
    void formatLineEmitsCanonicalFacetPanoramaStageFormat() {
        PanoramaStageReadback.MeanRgba mean = new PanoramaStageReadback.MeanRgba(
                127.5, 63.75, 191.25, 255.0, 65536);
        String line = PanoramaStageReadback.formatLine(1, 42L, "composite", 256, 256, mean);
        assertEquals("[Facet] FACET_PANORAMA_STAGE frame=1 gen=42 stage=composite size=256x256"
                + " pixels=65536 meanR=127.500 meanG=63.750 meanB=191.250 meanA=255.000"
                + " meanNorm=0.500000,0.250000,0.750000,1.000000", line);
    }

    @Test
    void computeMeanArgbUsesUploadChannelOrder() {
        // ARGB: px0 = A=255,R=16,G=32,B=48; px1 = A=127,R=48,G=64,B=80
        int[] argb = {0xFF102030, 0x7F304050};
        PanoramaStageReadback.MeanRgba mean = PanoramaStageReadback.computeMeanArgb(argb);
        assertEquals(2, mean.pixels());
        assertEquals(32.0, mean.meanR(), 1e-9);
        assertEquals(48.0, mean.meanG(), 1e-9);
        assertEquals(64.0, mean.meanB(), 1e-9);
        assertEquals(191.0, mean.meanA(), 1e-9);
        assertThrows(IllegalArgumentException.class,
                () -> PanoramaStageReadback.computeMeanArgb(new int[0]));
        assertThrows(IllegalArgumentException.class,
                () -> PanoramaStageReadback.computeMeanArgb(null));
    }

    @Test
    void decodedAndUploadLinesEmitCanonicalFormats() {
        PanoramaStageReadback.MeanRgba mean = new PanoramaStageReadback.MeanRgba(
                113.71, 125.53, 179.32, 255.0, 65536);
        assertEquals("[Facet] FACET_PANORAMA_DECODED face=0 gen=7 pixels=65536"
                + " meanR=113.710 meanG=125.530 meanB=179.320 meanA=255.000",
                PanoramaStageReadback.formatDecodedLine(0, 7L, mean));
        assertEquals("[Facet] FACET_PANORAMA_UPLOAD face=2 gen=7 pixels=65536"
                + " meanR=113.710 meanG=125.530 meanB=179.320 meanA=255.000",
                PanoramaStageReadback.formatUploadLine(2, 7L, mean));
        assertArrayEquals(new int[]{0, 2}, PanoramaStageReadback.UPLOAD_READBACK_FACES);
        assertEquals(1, PanoramaStageReadback.DIAG_MODE_TEXTURE);
        assertEquals(2, PanoramaStageReadback.DIAG_MODE_TEXEL_FETCH);
    }

    @Test
    void imageForViewResolvesBoundImageAndReturnsZeroForUnknownView() {
        long[] views = {0x1000L, 0x2000L, 0x3000L};
        long[] images = {0xAAAA0001L, 0xBBBB0002L, 0xCCCC0003L};
        assertEquals(0xAAAA0001L, PanoramaStageReadback.imageForView(0x1000L, views, images));
        assertEquals(0xCCCC0003L, PanoramaStageReadback.imageForView(0x3000L, views, images));
        assertEquals(0L, PanoramaStageReadback.imageForView(0x9999L, views, images));
        assertEquals(0L, PanoramaStageReadback.imageForView(0L,
                new long[0], new long[0]));
        assertThrows(IllegalArgumentException.class,
                () -> PanoramaStageReadback.imageForView(0x1000L, null, images));
        assertThrows(IllegalArgumentException.class,
                () -> PanoramaStageReadback.imageForView(0x1000L, views, null));
        assertThrows(IllegalArgumentException.class,
                () -> PanoramaStageReadback.imageForView(0x1000L,
                        new long[2], new long[3]));
    }

    @Test
    void descriptorMatchesUploadOnlyForTheSameNonZeroImage() {
        assertTrue(PanoramaStageReadback.descriptorMatchesUpload(0xABCDEFL, 0xABCDEFL));
        assertFalse(PanoramaStageReadback.descriptorMatchesUpload(0xABCDEFL, 0x123456L));
        assertFalse(PanoramaStageReadback.descriptorMatchesUpload(0L, 0xABCDEFL));
        assertFalse(PanoramaStageReadback.descriptorMatchesUpload(0L, 0L));
    }

    @Test
    void descriptorLineEmitsCanonicalFacetPanoramaDescriptorFormat() {
        PanoramaStageReadback.MeanRgba mean = new PanoramaStageReadback.MeanRgba(
                113.71, 125.53, 179.32, 255.0, 65536);
        assertEquals("[Facet] FACET_PANORAMA_DESCRIPTOR frame=1 gen=7 face=0"
                + " view=0x1a2b image=0x3c4d uploadImageMatch=true pixels=65536"
                + " meanR=113.710 meanG=125.530 meanB=179.320 meanA=255.000",
                PanoramaStageReadback.formatDescriptorLine(
                        1, 7L, 0, 0x1A2BL, 0x3C4DL, true, mean));
        assertEquals("[Facet] FACET_PANORAMA_DESCRIPTOR frame=2 gen=7 face=2"
                + " view=0x1a2b image=0x99 uploadImageMatch=false pixels=65536"
                + " meanR=113.710 meanG=125.530 meanB=179.320 meanA=255.000",
                PanoramaStageReadback.formatDescriptorLine(
                        2, 7L, 2, 0x1A2BL, 0x99L, false, mean));
        // K4 compares against the same faces K2 read back.
        assertArrayEquals(PanoramaStageReadback.UPLOAD_READBACK_FACES,
                PanoramaStageReadback.DESCRIPTOR_READBACK_FACES);
    }

    @Test
    void directPropertyIsRegisteredInFacetDebugFlags() {
        assertTrue(FacetDebugFlags.REGISTERED_PROPERTIES.contains(PanoramaStageReadback.PROPERTY),
                PanoramaStageReadback.PROPERTY + " must be registered in FacetDebugFlags");
    }

    private static void restoreProperty(String key, String previous) {
        if (previous == null) {
            System.clearProperty(key);
        } else {
            System.setProperty(key, previous);
        }
    }
}
