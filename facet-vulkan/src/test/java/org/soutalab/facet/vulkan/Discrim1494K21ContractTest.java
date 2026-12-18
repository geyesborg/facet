package org.soutalab.facet.vulkan;

import java.io.IOException;
import java.nio.IntBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.vulkan.terrain.lane1.K21FragmentCapture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract test for the #1494 K21 per-draw fragment join instrument
 * (facet-1494k21instr-1219, PREREG-K21 in facet-1494faild2-1219/PREREG-K21.md).
 * The pure aggregate is executed directly on synthetic capture buffers.
 * The device seats (shader variant, descriptor binding, sink-seat join)
 * exist only as wiring inside the draw/present bodies, so their shape is
 * the contract (per the repository rule for such seats).
 */
class Discrim1494K21ContractTest {

    private static int pack(int r, int g, int b, int a) {
        return r | (g << 8) | (b << 16) | (a << 24);
    }

    private static IntBuffer buffer(int[][] entries) {
        int[] words = new int[1 + K21FragmentCapture.CAP * K21FragmentCapture.ENTRY_WORDS];
        words[0] = entries.length;
        for (int i = 0; i < entries.length; i++) {
            System.arraycopy(entries[i], 0, words, 1 + i * K21FragmentCapture.ENTRY_WORDS,
                    K21FragmentCapture.ENTRY_WORDS);
        }
        return IntBuffer.wrap(words);
    }

    @Test
    void aggregateCountsJoinedFragments() {
        int black = pack(0, 0, 0, 255);
        int live = pack(200, 100, 50, 255);
        IntBuffer buf = buffer(new int[][]{
                {black, live, Float.floatToIntBits(0.0f), live, black, 1},
                {live, black, Float.floatToIntBits(0.5f), live, black, 1},
                {live, live, Float.floatToIntBits(1.0f), black, black, 1},
                {live, live, Float.floatToIntBits(0.0f), live, live, 0},
        });
        K21FragmentCapture.Counts c = K21FragmentCapture.aggregate(buf);
        assertEquals(3, c.fragN(), "unmarked entries are not joined fragments");
        assertEquals(1, c.texelBlack());
        assertEquals(1, c.fragColorBlack());
        assertEquals(1, c.fogged(), "only factor>=0.999 AND black fog colour is fogged");
        assertEquals(3, c.outBlack());
    }

    @Test
    void purePredicates() {
        assertTrue(K21FragmentCapture.rgbBlack(pack(0, 0, 0, 0)));
        assertFalse(K21FragmentCapture.rgbBlack(pack(0, 0, 1, 255)));
        assertTrue(K21FragmentCapture.fogged(0.999f, pack(0, 0, 0, 255)));
        assertFalse(K21FragmentCapture.fogged(0.998f, pack(0, 0, 0, 255)));
        assertFalse(K21FragmentCapture.fogged(1.0f, pack(1, 0, 0, 255)));
    }

    private static String sourceOf(String relative) throws IOException {
        Path here = Paths.get("").toAbsolutePath();
        Path p = here.resolve("facet-vulkan/src/main/java/org/soutalab/facet/vulkan/" + relative);
        if (!Files.exists(p)) {
            p = here.resolve("src/main/java/org/soutalab/facet/vulkan/" + relative);
        }
        return Files.readString(p);
    }

    @Test
    void auditTextCarriesK21Fields() throws IOException {
        String src = sourceOf("Discrim1494PresentProbe.java");
        assertTrue(src.contains("k21Joined=("), "K21a joined identity must ride the audit text");
        assertTrue(src.contains("k21FragN="), "K21b fragment count must ride the audit text");
        assertTrue(src.contains("k21TexelBlack="), "K21b texel black count must ride the audit text");
        assertTrue(src.contains("k21FragColorBlack="), "K21b fragColor black count must ride the audit text");
        assertTrue(src.contains("k21Fogged="), "K21b fogged count must ride the audit text");
        assertTrue(src.contains("k21OutBlack="), "K21b outColor black count must ride the audit text");
        assertTrue(src.contains("k21PostSinkBlack="), "K21c post-sink black must ride the audit text");
        assertTrue(src.contains("noteK21Joined"), "the probe must expose the K21a join seat");
        assertTrue(src.contains("noteK21Capture"), "the probe must expose the K21b capture seat");
    }

    @Test
    void sinkSeatJoinsAndShaderCaptures() throws IOException {
        String lane1 = sourceOf("terrain/lane1/Lane1TerrainFrontend.java");
        assertTrue(lane1.contains("noteK21Joined"),
                "the sink seat must join the batch identity when the occlusion query opens");
        assertTrue(lane1.contains("K21FragmentCapture.CAPTURE_BINDING"),
                "the capture family must bind the K21 buffer");
        assertTrue(lane1.contains("TERRAIN_FRAGMENT_K21"),
                "the axis program must compile the K21 capture variant when armed");
        assertTrue(lane1.contains("GENERAL_FRAGMENT_K21"),
                "the general program must compile the K21 capture variant when armed");
        String shaders = sourceOf("terrain/lane1/Lane1Shaders.java");
        assertTrue(shaders.contains("atomicAdd(k21Words[0]"),
                "the K21 shader variant must append via the counter word");
        assertTrue(shaders.contains("packUnorm4x8(fog.fogColor)"),
                "the K21 shader variant must capture the fog colour");
    }
}
