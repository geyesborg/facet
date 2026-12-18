package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.vulkan.VulkanDirectGlSink.ResolvedSampler;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * The #1822 next68 contract for {@code VulkanDirectGlSink.resolveSamplers}' record seat.
 * prodwave26 (candidate 6) already moved the result array into the program's scratch, but
 * every seat still allocated a fresh {@link ResolvedSampler} record on every call - one per
 * bound sampler, on every draw and compute dispatch that carries samplers. The seats now
 * refill through {@code facet$reuseResolvedSampler}: a seat whose resolved values are
 * unchanged since the previous call keeps its record.
 * <p>
 * The reuse is equivalence-only: the record is immutable and every consumer
 * ({@code allocateSamplerSet}, {@code SamplerSetKey.copyOf}, the sampler census lines)
 * reads components and never identity, so a kept record is indistinguishable from a fresh
 * one carrying the same values. The execution tests drive the production helper directly.
 * One assertion set is a source pin, and says so per AGENTS.md: that {@code resolveSamplers}
 * itself routes both of its seats through the helper is a wiring shape no device-free
 * execution can observe (the entry point needs a live device and bound textures), so the
 * shape itself is the contract there.
 */
class ResolvedSamplerReuseContractTest {

    private static final Path SOURCE_ROOT = locateSourceRoot();

    private static Path locateSourceRoot() {
        Path dir = Path.of("").toAbsolutePath();
        for (int i = 0; i < 8 && dir != null; i++) {
            Path candidate = dir.resolve("src/main/java");
            if (Files.isDirectory(candidate)) {
                return candidate;
            }
            dir = dir.getParent();
        }
        throw new IllegalStateException("src/main/java not found above the working directory");
    }

    private static String read(String relative) throws IOException {
        return Files.readString(SOURCE_ROOT.resolve(relative)).replace("\r\n", "\n");
    }

    private static final long IMAGE = 101L;
    private static final long VIEW = 202L;
    private static final long SAMPLER = 303L;
    private static final int LAYOUT = 10002; // VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL

    @Test
    void emptySeatAllocatesTheResolvedValues() {
        ResolvedSampler made = VulkanDirectGlSink.facet$reuseResolvedSampler(
                null, IMAGE, VIEW, SAMPLER, LAYOUT, null);
        assertEquals(new ResolvedSampler(IMAGE, VIEW, SAMPLER, LAYOUT, null), made);
    }

    @Test
    void unchangedSeatKeepsItsRecord() {
        ResolvedSampler prev = new ResolvedSampler(IMAGE, VIEW, SAMPLER, LAYOUT, null);
        ResolvedSampler kept = VulkanDirectGlSink.facet$reuseResolvedSampler(
                prev, IMAGE, VIEW, SAMPLER, LAYOUT, null);
        assertSame(prev, kept, "an unchanged seat must not allocate a fresh record");
    }

    @Test
    void unchangedExternalSeatKeepsItsRecord() {
        VulkanGlTexture external = VulkanGlTexture.uncreatedForTest();
        ResolvedSampler prev = new ResolvedSampler(IMAGE, VIEW, SAMPLER, LAYOUT, external);
        ResolvedSampler kept = VulkanDirectGlSink.facet$reuseResolvedSampler(
                prev, IMAGE, VIEW, SAMPLER, LAYOUT, external);
        assertSame(prev, kept);
    }

    @Test
    void anyChangedComponentAllocatesAFreshRecord() {
        ResolvedSampler prev = new ResolvedSampler(IMAGE, VIEW, SAMPLER, LAYOUT, null);
        assertFresh(prev, IMAGE + 1, VIEW, SAMPLER, LAYOUT, null);
        assertFresh(prev, IMAGE, VIEW + 1, SAMPLER, LAYOUT, null);
        assertFresh(prev, IMAGE, VIEW, SAMPLER + 1, LAYOUT, null);
        assertFresh(prev, IMAGE, VIEW, SAMPLER, LAYOUT + 1, null);
        assertFresh(prev, IMAGE, VIEW, SAMPLER, LAYOUT, VulkanGlTexture.uncreatedForTest());
    }

    @Test
    void droppedExternalTextureAllocatesAFreshRecord() {
        VulkanGlTexture external = VulkanGlTexture.uncreatedForTest();
        ResolvedSampler prev = new ResolvedSampler(IMAGE, VIEW, SAMPLER, LAYOUT, external);
        ResolvedSampler fresh = VulkanDirectGlSink.facet$reuseResolvedSampler(
                prev, IMAGE, VIEW, SAMPLER, LAYOUT, null);
        assertNotSame(prev, fresh);
        assertEquals(new ResolvedSampler(IMAGE, VIEW, SAMPLER, LAYOUT, null), fresh);
    }

    private static void assertFresh(ResolvedSampler prev, long image, long view, long sampler,
            int layout, VulkanGlTexture external) {
        ResolvedSampler fresh = VulkanDirectGlSink.facet$reuseResolvedSampler(
                prev, image, view, sampler, layout, external);
        assertNotSame(prev, fresh, "a changed component must allocate a fresh record");
        assertEquals(new ResolvedSampler(image, view, sampler, layout, external), fresh,
                "the fresh record must carry exactly the newly resolved values");
    }

    @Test
    void resolveSamplersRoutesBothSeatsThroughTheHelper() throws IOException {
        String source = read("org/soutalab/facet/vulkan/VulkanDirectGlSink.java");
        int helperCalls = source.split("facet\\$reuseResolvedSampler\\(resolved\\[i\\]", -1).length - 1;
        assertEquals(2, helperCalls,
                "both resolveSamplers seats (sampled-image and registry-texture) must reuse");
        int recordNews = source.split("new ResolvedSampler\\(", -1).length - 1;
        assertEquals(1, recordNews,
                "the helper is the only record allocation left in the sink "
                        + "(the scratch array's new ResolvedSampler[...] is not a record)");
    }
}
