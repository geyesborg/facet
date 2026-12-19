package org.soutalab.facet.core.nativecomp;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The #1822 scratch contract for the panorama composite's screen crop.
 * <p>
 * {@code PanoramaVulkanSink}'s composite record resolved the crop through
 * {@code NativePanoramaPlan.screenCrop}, paying one {@code float[2]} on every
 * panorama frame. Its only use is the push-buffer fill a few statements later,
 * which reads both components synchronously and retains nothing, so the sink
 * now refills its {@code compositeCropScratch} through {@code screenCropInto}.
 * <p>
 * The execution tests drive the production into-form and judge by the returned
 * array: the caller's instance comes back, in agreement with the allocating
 * form, with every slot overwritten. One assertion is a source pin, and says
 * so per AGENTS.md: which form the composite record calls is a wiring shape no
 * device-free execution can observe (the record itself is device-bound), so
 * the shape itself is the contract there.
 */
class PanoramaScreenCropScratchContractTest {

    private static final String SINK =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/PanoramaVulkanSink.java";

    private static String read(String repoRelative) throws IOException {
        return Files.readString(findRepoFile(repoRelative)).replace("\r\n", "\n");
    }

    private static Path findRepoFile(String repoRelative) {
        Path direct = Paths.get(repoRelative);
        if (Files.exists(direct)) {
            return direct;
        }
        Path fromModule = Paths.get("..").resolve(repoRelative);
        if (Files.exists(fromModule)) {
            return fromModule;
        }
        return direct;
    }

    @Test
    void screenCropIntoReturnsTheCallersArrayInAgreementWithScreenCrop() {
        int[][] sizes = {{1920, 1080}, {1080, 1920}, {256, 256}, {0, 0}, {1, 7}};
        for (int[] size : sizes) {
            float[] out = {9.0f, 8.0f};
            float[] filled = NativePanoramaPlan.screenCropInto(size[0], size[1], out);
            assertSame(out, filled);
            assertArrayEquals(NativePanoramaPlan.screenCrop(size[0], size[1]), filled);
        }
    }

    @Test
    void aSecondRefillLeavesNoComponentOfTheFirstBehind() {
        float[] out = new float[2];
        NativePanoramaPlan.screenCropInto(1920, 1080, out);
        float[] first = {out[0], out[1]};
        float[] refilled = NativePanoramaPlan.screenCropInto(1080, 1920, out);
        assertSame(out, refilled);
        assertArrayEquals(NativePanoramaPlan.screenCrop(1080, 1920), refilled);
        assertFalse(first[0] == refilled[0] && first[1] == refilled[1],
                "a differently shaped frame must rewrite both slots");
    }

    @Test
    void theAllocatingFormKeepsItsFreshArraySemantics() {
        float[] a = NativePanoramaPlan.screenCrop(1920, 1080);
        float[] b = NativePanoramaPlan.screenCrop(1920, 1080);
        assertFalse(a == b, "screenCrop must keep handing out a fresh array");
        assertArrayEquals(a, b);
    }

    @Test
    void theCompositeRecordReadsThroughTheIntoForm() throws IOException {
        String sink = read(SINK);
        int at = sink.indexOf("screenCropInto(");
        assertTrue(at >= 0, "the composite record must resolve through the into-form");
        String call = sink.substring(at, at + 200);
        assertTrue(call.contains("compositeCropScratch"),
                "the composite record must refill the sink's crop scratch");
        assertFalse(sink.contains("NativePanoramaPlan.screenCrop(screenWidth"),
                "the composite record must not pay the allocating form");
    }
}
