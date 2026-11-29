package org.soutalab.celtium.vulkan.terrain.lane1;

import org.junit.jupiter.api.Test;
import org.soutalab.celtium.core.geometry.GeneralQuad;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The last-mile contract of the liquid tint (ledger R-106): the mesher packs a
 * general quad's resolved tint into the record's flags word (forge122
 * SectionMesher.tintFlags, used by both the general-quad gate and the fluid
 * emitter), and the general vertex shader reads that word back as bit 0 =
 * present, bits 8..15 / 16..23 / 24..31 = R / G / B. The scanner mapping
 * (which colour a liquid resolves to) is pinned in forge122's
 * ForgeSectionScannerTest and the mesher gate in SectionMesherTest; what no
 * test pinned was this packing-to-decode agreement and the record offset it
 * rides on. The gap was live: the mesher's original whole-word shift
 * ({@code 1 | (tint << 8)} of a {@code 0xRRGGBB} tint) put the blue byte
 * where the shader reads red, so every general-path tint rendered with its
 * red and blue channels exchanged - invisible for the swamp colour
 * (0x617B64, whose R and B bytes nearly agree), wrong for any tint whose
 * channels differ. The decode below is transcribed from the shader exactly,
 * and the source pins keep the transcription honest.
 */
class GeneralTintDecodeContractTest {

    /** The mesher's packing, transcribed from SectionMesher.tintFlags. */
    private static int packFlags(int tint) {
        return tint == -1 ? 0
                : 1 | (((tint >>> 16) & 0xFF) << 8)
                        | (((tint >>> 8) & 0xFF) << 16)
                        | ((tint & 0xFF) << 24);
    }

    /** The shader's decode, transcribed from Lane1Shaders.GENERAL_VERTEX. */
    private static float[] decodeTint(int flags) {
        if ((flags & 1) == 0) {
            return new float[]{1.0f, 1.0f, 1.0f};
        }
        return new float[]{
                ((flags >> 8) & 255) / 255.0f,
                ((flags >> 16) & 255) / 255.0f,
                ((flags >> 24) & 255) / 255.0f};
    }

    @Test
    void shaderReadsTheFlagsWordAndDecodesItsChannels() {
        String shader = Lane1Shaders.GENERAL_VERTEX;
        assertTrue(shader.contains(
                        "int flags = floatBitsToInt(generalWords[wordBase + 15u]);"),
                "the general vertex shader reads the flags from record word 15");
        assertTrue(shader.contains("vec3 tint = ((flags & 1) != 0)"),
                "bit 0 of the flags word gates the tint");
        assertTrue(shader.contains(
                        "vec3(float((flags >> 8) & 255), float((flags >> 16) & 255),"
                                + " float((flags >> 24) & 255)) / 255.0"),
                "the tint channels come from flags bits 8..15 / 16..23 / 24..31");
        assertTrue(shader.contains(": vec3(1.0);"),
                "an untinted quad falls back to white");
    }

    @Test
    void flagsRideAtRecordWord15() {
        // GeneralQuad.writeTo places flags at byte offset 60 of the 84 B
        // record; the shader's wordBase + 15 must be that same word.
        GeneralQuad quad = new GeneralQuad(new float[12], 0, 0, 0, packFlags(0x617B64));
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment segment = arena.allocate(GeneralQuad.BYTE_SIZE);
            quad.writeTo(segment, 0L);
            assertEquals(0x647B6101,
                    segment.get(ValueLayout.JAVA_INT, 15L * Integer.BYTES),
                    "the flags word sits at word 15 of the record");
            assertEquals(21L, GeneralQuad.BYTE_SIZE / Integer.BYTES,
                    "the record is 21 words, so wordBase + 15 stays inside it");
        }
    }

    @Test
    void swampWaterColourSurvivesThePackDecodeRoundTrip() {
        // The contract tint of the reshoot Run B verdict: the swamp biome's
        // water colour 0x617B64, resolved per liquid cell by the scanner.
        float[] tint = decodeTint(packFlags(0x617B64));
        assertEquals(0x61 / 255.0f, tint[0], 1e-6f, "red channel");
        assertEquals(0x7B / 255.0f, tint[1], 1e-6f, "green channel");
        assertEquals(0x64 / 255.0f, tint[2], 1e-6f, "blue channel");
    }

    @Test
    void plainsWaterStaysIdenticalWithAndWithoutTint() {
        // Plains water resolves to white (the default water colour): the
        // multiply must be the identity there, as the reshoot Run A baseline
        // confirmed - and a handler-less liquid (NO_TINT) takes the same
        // identity through the fallback.
        float[] white = decodeTint(packFlags(0xFFFFFF));
        float[] none = decodeTint(packFlags(-1));
        for (int channel = 0; channel < 3; channel++) {
            assertEquals(1.0f, white[channel], 1e-6f, "white tint channel " + channel);
            assertEquals(1.0f, none[channel], 1e-6f, "no-tint channel " + channel);
        }
    }

    @Test
    void channelsLandInTheirOwnBytes() {
        // A colour with three distinct bytes: a shift or swap anywhere in the
        // pack/decode pair shows up as a channel permutation here.
        float[] tint = decodeTint(packFlags(0x3F80C0));
        assertEquals(0x3F / 255.0f, tint[0], 1e-6f, "red byte");
        assertEquals(0x80 / 255.0f, tint[1], 1e-6f, "green byte");
        assertEquals(0xC0 / 255.0f, tint[2], 1e-6f, "blue byte");
    }
}
