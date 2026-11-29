package org.soutalab.celtium.vulkan;

import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract of the R-125 atlas rect-hash census (instrument 3): the FNV-1a hash is the
 * standard one (so a capture hash and a supply hash are comparable across runs), the
 * missing-pattern detector accepts exactly the black/magenta checkerboard and nothing
 * else, and an unarmed census reads as unwatched rather than inventing an atlas.
 */
class AtlasRectHashCensusTest {

    @Test
    void fnv1aMatchesTheStandardVectors() {
        assertEquals(0xcbf29ce484222325L, AtlasRectHashCensus.fnv1a(ByteBuffer.wrap(new byte[0]), 0),
                "the empty input hashes to the offset basis");
        assertEquals(0xaf63dc4c8601ec8cL,
                AtlasRectHashCensus.fnv1a(ByteBuffer.wrap(new byte[]{0x61}), 1),
                "FNV-1a 64 of 'a'");
        assertEquals(0x85944171f73967e8L,
                AtlasRectHashCensus.fnv1a(ByteBuffer.wrap("foobar".getBytes(java.nio.charset.StandardCharsets.US_ASCII)), 6),
                "FNV-1a 64 of 'foobar'");
    }

    @Test
    void fnv1aRespectsTheByteCountNotTheBufferSize() {
        ByteBuffer buffer = ByteBuffer.wrap(new byte[]{0x61, 0x62, 0x63});
        assertEquals(AtlasRectHashCensus.fnv1a(ByteBuffer.wrap(new byte[]{0x61}), 1),
                AtlasRectHashCensus.fnv1a(buffer, 1),
                "bytes past the count do not enter the hash");
    }

    /** A w x h RGBA8 surface filled by the given per-pixel colour function. */
    private static ByteBuffer surface(int w, int h, java.util.function.IntFunction<int[]> pixel) {
        ByteBuffer buffer = ByteBuffer.allocate(w * h * 4);
        for (int i = 0; i < w * h; i++) {
            int[] rgba = pixel.apply(i);
            buffer.put((byte) rgba[0]).put((byte) rgba[1]).put((byte) rgba[2]).put((byte) rgba[3]);
        }
        buffer.flip();
        return buffer;
    }

    @Test
    void checkerboardOfBlackAndMagentaIsTheMissingPattern() {
        ByteBuffer surface = surface(4, 4, i -> (i % 2 == 0)
                ? new int[]{0, 0, 0, 255} : new int[]{255, 0, 255, 255});
        assertTrue(AtlasRectHashCensus.isMissingPattern(surface, 4, 0, 0, 4, 4));
    }

    @Test
    void solidBlackOrSolidMagentaAloneIsNotThePattern() {
        ByteBuffer black = surface(4, 4, i -> new int[]{0, 0, 0, 255});
        assertFalse(AtlasRectHashCensus.isMissingPattern(black, 4, 0, 0, 4, 4),
                "one colour only: a dark sprite, not the checkerboard");
        ByteBuffer magenta = surface(4, 4, i -> new int[]{255, 0, 255, 255});
        assertFalse(AtlasRectHashCensus.isMissingPattern(magenta, 4, 0, 0, 4, 4));
    }

    @Test
    void oneOffPatternPixelBreaksThePattern() {
        ByteBuffer surface = surface(4, 4, i -> i == 5
                ? new int[]{10, 20, 30, 255}
                : (i % 2 == 0 ? new int[]{0, 0, 0, 255} : new int[]{255, 0, 255, 255}));
        assertFalse(AtlasRectHashCensus.isMissingPattern(surface, 4, 0, 0, 4, 4));
    }

    @Test
    void transparentBlackIsNotThePattern() {
        // Capture-store holes are zero-filled (transparent black): they must never read
        // as the missing texture, which is the confusion the diagnosis ruled out on paper.
        ByteBuffer surface = surface(4, 4, i -> (i % 2 == 0)
                ? new int[]{0, 0, 0, 0} : new int[]{255, 0, 255, 255});
        assertFalse(AtlasRectHashCensus.isMissingPattern(surface, 4, 0, 0, 4, 4));
    }

    @Test
    void rectHashCoversOnlyTheRect() {        ByteBuffer surface = surface(4, 4, i -> new int[]{i, i, i, 255});
        long whole = AtlasRectHashCensus.fnv1aRect(surface, 4, 0, 0, 4, 4);
        long part = AtlasRectHashCensus.fnv1aRect(surface, 4, 1, 1, 2, 2);
        assertTrue(whole != part, "different spans hash differently");
        assertEquals(part, AtlasRectHashCensus.fnv1aRect(surface, 4, 1, 1, 2, 2),
                "the same rect hashes the same");
    }

    @Test
    void unarmedCensusReadsUnwatched() {
        // No test arms the watch, so the process-wide census is unarmed in this JVM: the
        // summary must say so rather than inventing an atlas reading.
        assertEquals("atlasRectHash=[unwatched]", AtlasRectHashCensus.summary(null));
    }
}
