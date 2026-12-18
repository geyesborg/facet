package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.frame.ActiveRenderTargets;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The #1822 next63 scratch contract for the masked-clear temporaries in
 * {@code VulkanDirectGlSink.recordFramebufferClear}: the per-clear format array
 * (previously a stream {@code toArray()}) and the per-clear {@code float[4]}
 * colour are the sink's reused scratches, refilled in place through
 * {@code facet$maskedClearFormatsInto} / {@code facet$maskedClearColourInto},
 * not fresh allocations on every masked clear.
 * <p>
 * The execution tests drive the production fills and judge by the returned
 * state: the same array instance comes back at a stable attachment count with
 * every slot overwritten, a changed count yields an exact-size replacement
 * (the consumer reads the array's length), and the colour fill overwrites all
 * four channels. That is sound because
 * {@code MaskedClearDraw.recordInPassDynamicFormats} consumes both arrays
 * synchronously - it builds its cache key and pipeline from the format values
 * and reads the colour into stack push constants - retains neither, and never
 * re-enters {@code recordFramebufferClear} while a clear is being recorded.
 * <p>
 * One assertion is a source pin, and says so per AGENTS.md: which arrays the
 * clear passes is a wiring shape no device-free execution can observe (the
 * clear itself is device-bound), so the shape itself is the contract there.
 * The pin is scoped to the {@code recordFramebufferClear} body.
 */
class MaskedClearFormatsScratchContractTest {

    private static final String SINK =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanDirectGlSink.java";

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

    private static ActiveRenderTargets.RenderTargetView view(int format) {
        return new ActiveRenderTargets.RenderTargetView(0L, format,
                ActiveRenderTargets.LoadOp.LOAD, ActiveRenderTargets.StoreOp.STORE);
    }

    @Test
    void theFormatsFillReturnsTheScratchWithEveryFormatInOrder() {
        int[] scratch = {9, 9, 9};
        int[] filled = VulkanDirectGlSink.facet$maskedClearFormatsInto(scratch,
                List.of(view(37), view(44), view(50)));
        assertSame(scratch, filled);
        assertArrayEquals(new int[] {37, 44, 50}, filled);
    }

    @Test
    void aSecondFormatsFillAtTheSameCountLeavesNothingOfTheFirst() {
        int[] scratch = VulkanDirectGlSink.facet$maskedClearFormatsInto(null,
                List.of(view(1), view(2)));
        int[] refilled = VulkanDirectGlSink.facet$maskedClearFormatsInto(scratch,
                List.of(view(97), view(98)));
        assertSame(scratch, refilled);
        assertArrayEquals(new int[] {97, 98}, refilled);
    }

    @Test
    void aChangedAttachmentCountYieldsAnExactSizeReplacement() {
        int[] scratch = VulkanDirectGlSink.facet$maskedClearFormatsInto(null,
                List.of(view(1), view(2)));
        int[] grown = VulkanDirectGlSink.facet$maskedClearFormatsInto(scratch,
                List.of(view(3), view(4), view(5)));
        assertNotSame(scratch, grown);
        assertArrayEquals(new int[] {3, 4, 5}, grown);
    }

    @Test
    void theColourFillReturnsTheScratchWithEveryChannelOverwritten() {
        float[] scratch = {9.0f, 9.0f, 9.0f, 9.0f};
        float[] filled = VulkanDirectGlSink.facet$maskedClearColourInto(scratch,
                0.25f, 0.5f, 0.75f, 0.125f);
        assertSame(scratch, filled);
        assertArrayEquals(new float[] {0.25f, 0.5f, 0.75f, 0.125f}, filled);
    }

    @Test
    void theMaskedClearReusesItsOwnScratches() throws IOException {
        String sink = read(SINK);
        int at = sink.indexOf("private void recordFramebufferClear(");
        int end = sink.indexOf("private static int vkAspects", at);
        assertTrue(at >= 0 && end > at, "the framebuffer clear must be found");
        String body = sink.substring(at, end);
        assertTrue(body.contains("facet$maskedClearFormatsInto("),
                "the masked clear must refill the sink's formats scratch");
        assertTrue(body.contains("facet$maskedClearColourInto(this.maskedClearColourScratch"),
                "the masked clear must refill the sink's colour scratch");
        assertFalse(body.contains(".stream()"),
                "the masked clear must not stream the attachments into a fresh array");
        assertFalse(body.contains("new float[] {spec.r()"),
                "the masked clear must not allocate a fresh colour array");
    }
}
