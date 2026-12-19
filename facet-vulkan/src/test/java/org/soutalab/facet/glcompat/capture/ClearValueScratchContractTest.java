package org.soutalab.facet.glcompat.capture;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.vulkan.FramebufferClearState;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * #1822: the {@code GL_COLOR_CLEAR_VALUE} case of the capture float router
 * allocated a fresh {@code float[4]} on every {@code glGetFloatv} /
 * {@code glGetDoublev} query, only to read the four components synchronously
 * into the guest's output buffer. {@code mainClearValues} is an into-form
 * that rewrites all four components on every call, so the query now refills
 * one per-thread scratch (the next87 sampler-marshalling precedent in this
 * query family) and the allocating form is gone from the route.
 *
 * <p>The execution tests drive the production refill helper against the
 * live {@link FramebufferClearState} singleton and compare with the
 * into-form itself, so they hold whichever clear state the singleton
 * carries. One assertion is a source pin, and says so per AGENTS.md: which
 * form the router case calls is a wiring shape no device-free execution can
 * observe (the route needs an installed capture entry), so the shape itself
 * is the contract there.
 */
class ClearValueScratchContractTest {

    private static final String ROUTER =
            "facet-vulkan/src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureQueryRouter.java";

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
    void theRefillReturnsOneSharedScratchInstancePerThread() {
        float[] first = DirectGlCaptureQueryRouter.facet$mainClearValueScratch();
        float[] second = DirectGlCaptureQueryRouter.facet$mainClearValueScratch();
        assertSame(first, second, "the clear-value refill must reuse one scratch per thread");
        assertTrue(first.length == 4);
    }

    @Test
    void theRefillAgreesWithTheIntoForm() {
        float[] expected = new float[4];
        FramebufferClearState.current().mainClearValues(expected);
        float[] scratch = DirectGlCaptureQueryRouter.facet$mainClearValueScratch();
        assertArrayEquals(expected, scratch, 0.0f,
                "the scratch must carry exactly what mainClearValues writes");
    }

    @Test
    void aRefillFullyOverwritesAPreviousFill() {
        float[] scratch = DirectGlCaptureQueryRouter.facet$mainClearValueScratch();
        for (int i = 0; i < scratch.length; i++) {
            scratch[i] = -999.0f - i;
        }
        float[] expected = new float[4];
        FramebufferClearState.current().mainClearValues(expected);
        float[] refilled = DirectGlCaptureQueryRouter.facet$mainClearValueScratch();
        assertSame(scratch, refilled);
        assertArrayEquals(expected, refilled, 0.0f,
                "a refill must leave no component of a corrupted previous fill behind");
    }

    @Test
    void theRouterCaseReadsThroughTheScratch() throws IOException {
        String router = read(ROUTER);
        assertTrue(router.contains("float[] clearScratch = facet$mainClearValueScratch();"),
                "the GL_COLOR_CLEAR_VALUE case must read through the shared scratch");
        assertTrue(!router.contains("float[] clearScratch = new float[4];"),
                "the GL_COLOR_CLEAR_VALUE case must not allocate a fresh float[4] per query");
    }
}
