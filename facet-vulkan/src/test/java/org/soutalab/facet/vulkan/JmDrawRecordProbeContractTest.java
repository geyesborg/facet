package org.soutalab.facet.vulkan;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The record-layout and discrimination contract behind the #1608 draw-record read-back probe
 * (q-facet-v040-1712, {@code facet.jm.drawRecord}).
 * <p>
 * The probe reads a group's draw record as bytes at the offsets the record-reading shaders declare
 * ({@code immediate_position_tex_records.vert}: TexPad at 96..111, AlphaColour at 112..127, fog
 * colour at 128..143, fog params at 144..159, fog rows at 160..207). These tests pin those offsets
 * against a hand-built block, the fragment stage's fog-amount formula against its three modes, and
 * the pre-registered seat hints: fog armed with a high first-vertex amount is seat A, a negative
 * AlphaColour.x (the combine marker) is seat B.
 */
class JmDrawRecordProbeContractTest {

    /** A 256-byte push block with the given floats written at their record byte offsets. */
    private static ByteBuffer block(float... offsetThenValue) {
        ByteBuffer buffer = ByteBuffer.allocate(256).order(ByteOrder.nativeOrder());
        for (int i = 0; i + 1 < offsetThenValue.length; i += 2) {
            buffer.putFloat((int) offsetThenValue[i], offsetThenValue[i + 1]);
        }
        return buffer;
    }

    /** A POSITION_TEX group sampling the given GL texture name. */
    private static ImmediateGroup group(int texture) {
        return new ImmediateGroup(null, null, null, VulkanImmediateFormats.POSITION_TEX, texture, 0L,
                new int[16], 0L);
    }

    @Test
    void snapshotReadsTheShaderDeclaredOffsets() {
        ByteBuffer push = block(
                96, 0.25f,   // u_TexPad.x: the colour alpha v_Color is built from
                104, 0.5f,   // u_TexPad.z: the alpha reference a combine marker displaced
                112, -0.75f, // u_AlphaColour.x: negative is the combine marker
                116, 0.1f, 120, 0.2f, 124, 0.3f, // u_AlphaColour.yzw: colour / constant colour
                128, 0.7f, 132, 0.8f, 136, 0.9f, 140, 1.0f, // u_FogColor rgb + weight
                144, 0.01f, 148, 10.0f, 152, 100.0f, 156, 3.0f); // density, start, end, selector
        float[] f = JmDrawRecordProbe.facet$snapshot(push);
        assertEquals(0.25f, f[24], 1.0e-6f);
        assertEquals(0.5f, f[26], 1.0e-6f);
        assertEquals(-0.75f, f[28], 1.0e-6f);
        assertEquals(0.3f, f[31], 1.0e-6f);
        assertEquals(1.0f, f[35], 1.0e-6f);
        assertEquals(3.0f, f[39], 1.0e-6f);
    }

    @Test
    void fogAmountIsZeroWhenSelectorIsNone() {
        float[] f = JmDrawRecordProbe.facet$snapshot(block(140, 1.0f, 156, 0.0f));
        assertEquals(0.0f, JmDrawRecordProbe.facet$fogAmount(f, 1000.0f), 1.0e-6f);
    }

    @Test
    void fogAmountLinearRampReachesWeightAtEnd() {
        // Selector 3 (linear), start 10, end 100, weight 0.8: the shader's amount is
        // (1 - (end - distance) / (end - start)) * weight, so it is 0 at the start
        // distance, the full weight at the end, and half of it midway.
        float[] f = JmDrawRecordProbe.facet$snapshot(block(
                140, 0.8f, 148, 10.0f, 152, 100.0f, 156, 3.0f));
        assertEquals(0.0f, JmDrawRecordProbe.facet$fogAmount(f, 10.0f), 1.0e-6f);
        assertEquals(0.8f, JmDrawRecordProbe.facet$fogAmount(f, 100.0f), 1.0e-6f);
        assertEquals(0.4f, JmDrawRecordProbe.facet$fogAmount(f, 55.0f), 1.0e-6f);
    }

    @Test
    void fogAmountExponentialModesRiseWithDistance() {
        // Modes 1/2: weight = exp(-(density * distance)^n), amount = (1 - weight) * fog weight,
        // so the amount is 0 at the eye and saturates to the fog weight far away; the squared
        // mode (1) saturates faster than the plain exponential (2).
        float[] exp2 = JmDrawRecordProbe.facet$snapshot(block(140, 1.0f, 144, 0.1f, 156, 2.0f));
        assertEquals(0.0f, JmDrawRecordProbe.facet$fogAmount(exp2, 0.0f), 1.0e-6f);
        assertTrue(JmDrawRecordProbe.facet$fogAmount(exp2, 50.0f) > 0.99f);
        float[] expSquared = JmDrawRecordProbe.facet$snapshot(block(140, 1.0f, 144, 0.1f, 156, 1.0f));
        assertTrue(JmDrawRecordProbe.facet$fogAmount(expSquared, 50.0f)
                > JmDrawRecordProbe.facet$fogAmount(exp2, 50.0f));
    }

    @Test
    void fogDistanceUsesRowsAndRadialBit() {
        // Identity fog rows with a translation of (0, 0, -30): row 0's x is at 160, row 1's y
        // at 180, row 2's z at 200 and row 2's translation at 204. The eye position of the
        // origin is (0, 0, -30), so the plane distance is 30 and the radial distance is also 30.
        ByteBuffer push = block(160, 1.0f, 180, 1.0f, 200, 1.0f, 204, -30.0f, 156, 3.0f);
        float[] f = JmDrawRecordProbe.facet$snapshot(push);
        assertEquals(30.0f, JmDrawRecordProbe.facet$fogDistance(f, 0.0f, 0.0f, 0.0f), 1.0e-4f);
        // Selector 16 + 3 = 19: (selector >> 3) == 2 selects abs(eye.z).
        push.putFloat(156, 19.0f);
        f = JmDrawRecordProbe.facet$snapshot(push);
        assertEquals(30.0f, JmDrawRecordProbe.facet$fogDistance(f, 5.0f, 0.0f, 0.0f), 1.0e-4f);
    }

    @Test
    void targetNamesMatchOnlyListedTextures() {
        int[] names = {286, 287, 288, 289};
        assertTrue(JmDrawRecordProbe.facet$jmTextureTarget(287, names));
        assertFalse(JmDrawRecordProbe.facet$jmTextureTarget(46, names));
        assertFalse(JmDrawRecordProbe.facet$jmTextureTarget(287, null));
    }

    @Test
    void lineCarriesTheDiscriminationFieldsAndHints() {
        ImmediateGroup group = group(287);
        group.color = new float[] {1.0f, 1.0f, 1.0f, 1.0f};
        float[] f = JmDrawRecordProbe.facet$snapshot(block(
                96, 1.0f, 112, -0.5f, 116, 0.9f, 120, 0.9f, 124, 0.9f,
                140, 1.0f, 148, 0.0f, 152, 10.0f, 156, 3.0f));
        String line = JmDrawRecordProbe.facet$jmDrawRecordLine("record", 42L, 7, group,
                "texture/blend[rgb=7,10 a=1,10 op=0/0 mask=0xf]", f, new float[] {1.0f, 0.9f});
        assertTrue(line.contains("route=record"));
        assertTrue(line.contains("rec=7"));
        assertTrue(line.contains("tex=287"));
        assertTrue(line.contains("combine=1"));
        assertTrue(line.contains("fogArmed=1"));
        assertTrue(line.contains("fogAmount0=0.9"));
        assertTrue(line.contains("hintA=1"), line);
        assertTrue(line.contains("hintB=1"), line);
        assertTrue(line.contains("rgb=7,10"));
    }

    @Test
    void lineHintsStayOffForAnUnfoggedPlainGroup() {
        ImmediateGroup group = group(288);
        float[] f = JmDrawRecordProbe.facet$snapshot(block(96, 1.0f, 112, 0.0f));
        String line = JmDrawRecordProbe.facet$jmDrawRecordLine("push", 1L, -1, group, "texture/x", f,
                new float[] {0.0f, 0.0f});
        assertTrue(line.contains("combine=0"));
        assertTrue(line.contains("fogArmed=0"));
        assertTrue(line.contains("hintA=0"));
        assertTrue(line.contains("hintB=0"));
        assertFalse(line.contains("rec="));
    }

    @Test
    void readbackChannelSumsSeparateChannelsAndCountNonWhite() {
        int[] pixels = {0xFF102030, 0xFFFFFFFF, 0xFF00FF00};
        long[] sums = JmDrawRecordProbe.facet$channelSums(pixels);
        assertEquals(0x10 + 0xFF + 0x00, sums[0]);
        assertEquals(0x20 + 0xFF + 0xFF, sums[1]);
        assertEquals(0x30 + 0xFF + 0x00, sums[2]);
        assertEquals(3L * 0xFF, sums[3]);
        assertEquals(2L, sums[4]);
    }

    @Test
    void readbackRectSumsUsePresentedCoordinatesTopLeftOrigin() {
        // The read-back array is bottom-up relative to the presented dump, so array index 2 of a
        // 2x2 target is the presented top-left pixel. A rect named in presented coordinates must
        // aggregate that pixel, not the array's first pixel.
        int[] pixels = {0xFFFFFFFF, 0xFFFFFFFF, 0xFF102030, 0xFFFFFFFF};
        long[] sums = JmDrawRecordProbe.facet$channelSumsRect(pixels, 2, 2, new int[] {0, 0, 1, 1});
        assertEquals(0x10, sums[0]);
        assertEquals(0x20, sums[1]);
        assertEquals(0x30, sums[2]);
        assertEquals(0xFF, sums[3]);
        assertEquals(1L, sums[4]);
        long[] bottom = JmDrawRecordProbe.facet$channelSumsRect(pixels, 2, 2, new int[] {0, 1, 2, 1});
        assertEquals(0L, bottom[4]);
    }

    @Test
    void readbackRectIsClampedToTheTarget() {
        int[] clamped = JmDrawRecordProbe.facet$clampReadbackRect(new int[] {-1, -1, 3, 3}, 2, 2);
        assertEquals(0, clamped[0]);
        assertEquals(0, clamped[1]);
        assertEquals(2, clamped[2]);
        assertEquals(2, clamped[3]);
        assertNull(JmDrawRecordProbe.facet$clampReadbackRect(new int[] {5, 5, 2, 2}, 2, 2));
        assertNull(JmDrawRecordProbe.facet$clampReadbackRect(null, 2, 2));
    }

    @Test
    void readbackLineWithRectAppendsTheRectSection() {
        int[] pixels = {0xFFFFFFFF, 0xFFFFFFFF, 0xFF102030, 0xFFFFFFFF};
        String line = JmDrawRecordProbe.facet$jmReadbackLine("window", 300L, 7, pixels, 2, 2,
                new int[] {0, 0, 1, 1});
        assertTrue(line.contains("rect=0,0,1,1"));
        assertTrue(line.contains("rectMean=16,32,48,255"));
        assertTrue(line.contains("rectNonWhite=1/1"));
        String plain = JmDrawRecordProbe.facet$jmReadbackLine("window", 300L, 7, pixels, 2, 2);
        assertFalse(plain.contains("rect="));
    }

    @Test
    void readbackGateBlocksBorrowedSeatsOnlyWhenOwnedOnlyIsArmed() {
        assertTrue(JmDrawRecordProbe.facet$readbackGate(false, true));
        assertFalse(JmDrawRecordProbe.facet$readbackGate(true, true));
        assertTrue(JmDrawRecordProbe.facet$readbackGate(true, false));
        assertTrue(JmDrawRecordProbe.facet$readbackGate(false, false));
    }

    @Test
    void readbackLineCarriesTheSeatAndMeans() {
        String line = JmDrawRecordProbe.facet$jmReadbackLine("window", 300L, 7,
                new int[] {0xFF000000, 0xFFFFFFFF}, 2, 1);
        assertTrue(line.contains("FACET_JM_DRAW_READBACK seat=window frame=300"));
        assertTrue(line.contains("mean=127,127,127,255"));
        assertTrue(line.contains("nonWhite=1/2"));
    }
}
