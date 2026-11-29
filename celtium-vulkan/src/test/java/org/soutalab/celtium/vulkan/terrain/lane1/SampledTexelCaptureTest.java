package org.soutalab.celtium.vulkan.terrain.lane1;

import org.junit.jupiter.api.Test;

import java.nio.IntBuffer;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The pure halves of the R-125 sampling instrument: the arming parse, the entry
 * packing the capture variants write, Part B's staging transform, and Part A's drain
 * aggregation. The GPU halves are device-bound and pinned by source shape in
 * {@link SampledTexelCaptureWiringTest}; these tests pin the readings' arithmetic so
 * a drain line can be trusted to say what the buffer held.
 */
class SampledTexelCaptureTest {

    @Test
    void armingParseAcceptsOnlyTheRegisteredForms() {
        assertTrue(SampledTexelCapture.parseArmed("1"));
        assertTrue(SampledTexelCapture.parseArmed("true"));
        assertTrue(SampledTexelCapture.parseArmed("TRUE"));
        assertFalse(SampledTexelCapture.parseArmed("0"));
        assertFalse(SampledTexelCapture.parseArmed("false"));
        assertFalse(SampledTexelCapture.parseArmed("yes"));
        assertFalse(SampledTexelCapture.parseArmed(""));
        assertFalse(SampledTexelCapture.parseArmed(null));
    }

    @Test
    void cellPackingRoundTripsTheExhibitsCells() {
        assertEquals(11, SampledTexelCapture.cellU(SampledTexelCapture.packCell(11, 6)));
        assertEquals(6, SampledTexelCapture.cellV(SampledTexelCapture.packCell(11, 6)));
        assertEquals(26, SampledTexelCapture.cellU(SampledTexelCapture.packCell(26, 25)));
        assertEquals(25, SampledTexelCapture.cellV(SampledTexelCapture.packCell(26, 25)));
        assertEquals(0, SampledTexelCapture.packCell(0, 0));
    }

    @Test
    void texelPackingMatchesPackUnorm4x8() {
        // Red in the low byte, alpha in the high byte; 0.5 rounds to 128.
        assertEquals(0xFF0000FF, SampledTexelCapture.packTexel(1.0f, 0.0f, 0.0f, 1.0f));
        assertEquals(0xFF808080, SampledTexelCapture.packTexel(0.5f, 0.5f, 0.5f, 1.0f));
        assertEquals(0xFFFFFFFF, SampledTexelCapture.packTexel(1.0f, 1.0f, 1.0f, 1.0f));
        // Out-of-range components clamp before rounding, like the GLSL builtin.
        assertEquals(0xFF0000FF, SampledTexelCapture.packTexel(2.0f, -1.0f, 0.0f, 1.0f));
        assertEquals("#FF808080", SampledTexelCapture.texelHex(0xFF808080));
        assertEquals("#FF00FF00", SampledTexelCapture.texelHex(
                SampledTexelCapture.packTexel(0.0f, 1.0f, 0.0f, 1.0f)));
    }

    @Test
    void stagedTransformIsTheSinksOwnArithmetic() {
        assertArrayEquals(new int[]{120, 1, 42, 42},
                SampledTexelCapture.expectedStaged(120, 7, 42));
        int[] staged = {120, 1, 42, 42, 6, 1, 0, 9};
        assertTrue(SampledTexelCapture.stagedMatches(staged, 0, 120, 7, 42));
        assertTrue(SampledTexelCapture.stagedMatches(staged, 4, 6, 0, 9));
        // A staging that dropped the *6 (quads staged as vertices) must not match.
        assertFalse(SampledTexelCapture.stagedMatches(staged, 0, 120, 20, 42));
        // A record naming another section's slot must not match.
        assertFalse(SampledTexelCapture.stagedMatches(staged, 4, 6, 0, 8));
    }

    @Test
    void aggregationNamesCellsTexelsLodsAndPixels() {
        int[] raw = new int[4 * 4];
        put(raw, 0, SampledTexelCapture.packCell(11, 6),
                SampledTexelCapture.packTexel(1.0f, 1.0f, 1.0f, 1.0f), 0.5f, SampledTexelCapture.STREAM_AXIS);
        put(raw, 1, SampledTexelCapture.packCell(11, 6),
                SampledTexelCapture.packTexel(1.0f, 1.0f, 1.0f, 1.0f), 1.5f, SampledTexelCapture.STREAM_AXIS);
        put(raw, 2, SampledTexelCapture.packCell(26, 25),
                SampledTexelCapture.packTexel(1.0f, 0.0f, 1.0f, 1.0f), 0.0f, SampledTexelCapture.STREAM_GENERAL);
        // Entry 3 stays all-zero: unwritten, and must be skipped.

        List<String> lines = SampledTexelCapture.aggregate(IntBuffer.wrap(raw));
        String joined = String.join("\n", lines);
        assertTrue(joined.contains("CELTIUM_SAMPLED_TEXEL captured=3 distinct=2"), joined);
        assertTrue(joined.contains("CELTIUM_SAMPLED_TEXEL_AGG cell=(11,6) texel=#FFFFFFFF"
                + " count=2 lod=[0.500,1.500] streams=axis"), joined);
        assertTrue(joined.contains("CELTIUM_SAMPLED_TEXEL_AGG cell=(26,25) texel=#FFFF00FF"
                + " count=1 lod=[0.000,0.000] streams=general"), joined);
        // The dominant aggregate's pixels come with framebuffer coordinates.
        assertTrue(joined.contains("CELTIUM_SAMPLED_TEXEL_PX cell=(11,6) texel=#FFFFFFFF"
                + " at=(0,0) lod=0.500 stream=axis"), joined);
        assertTrue(joined.contains("CELTIUM_SAMPLED_TEXEL_PX cell=(11,6) texel=#FFFFFFFF"
                + " at=(1,0) lod=1.500 stream=axis"), joined);
        assertTrue(joined.contains("CELTIUM_SAMPLED_TEXEL_PX cell=(26,25) texel=#FFFF00FF"
                + " at=(2,0) lod=0.000 stream=general"), joined);
    }

    @Test
    void aggregationOfAnUnwrittenBufferIsAnEmptyReading() {
        List<String> lines = SampledTexelCapture.aggregate(IntBuffer.wrap(new int[8]));
        assertEquals(1, lines.size());
        assertTrue(lines.get(0).contains("captured=0 distinct=0"), lines.get(0));
    }

    private static void put(int[] raw, int entry, int packedCell, int packedTexel,
                            float lod, int stream) {
        raw[entry * 4] = packedCell;
        raw[entry * 4 + 1] = packedTexel;
        raw[entry * 4 + 2] = Float.floatToIntBits(lod);
        raw[entry * 4 + 3] = stream;
    }
}
