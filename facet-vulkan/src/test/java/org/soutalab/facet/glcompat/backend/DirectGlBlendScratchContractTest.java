package org.soutalab.facet.glcompat.backend;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The #1822 next90 scratch contract for the per-attachment blend resolution
 * (fresh census on main 7e836a1dd, after the next76-next89 seats landed).
 * {@code DirectGlStateTracker.perAttachmentBlend()} runs on every direct-GL
 * draw through {@code pushExtendedState}; on its deviating path it resolved
 * all {@code DRAW_BUFFER_SLOTS} slots through the copying getters
 * {@code blendFuncForBuffer} / {@code blendEquationForBuffer}, paying one
 * {@code int[4]} plus one {@code int[2]} allocation per slot per draw
 * (a clone where a per-buffer set was recorded). That sole production
 * caller reads the resolved values synchronously by index, never retains
 * the arrays, and never re-enters the resolution, so it now reads the
 * tracker's shared refill scratches; the copying getters keep their copy
 * semantics for every other caller.
 * <p>
 * The execution tests drive the production tracker state. One assertion
 * is a source pin, and says so per AGENTS.md: which getter form
 * {@code perAttachmentBlend} calls is a wiring shape no device-free
 * execution can observe (the push needs a live sink), so the shape itself
 * is the contract there.
 */
final class DirectGlBlendScratchContractTest {

    private static final int SRC_ALPHA = 0x0302;
    private static final int ONE_MINUS_SRC_ALPHA = 0x0303;
    private static final int ONE = 1;
    private static final int ZERO = 0;
    private static final int FUNC_ADD = 0x8006;
    private static final int FUNC_SUBTRACT = 0x800A;
    private static final int MIN = 0x8007;
    private static final int MAX = 0x8008;

    private static final String TRACKER =
            "facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlStateTracker.java";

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

    private static DirectGlStateTracker tracker() {
        return new DirectGlStateTracker(new DirectGlRuntime());
    }

    @Test
    void theScratchesAreOneSharedInstancePerTracker() {
        DirectGlStateTracker tracker = tracker();
        assertSame(tracker.blendFuncScratchForBuffer(0), tracker.blendFuncScratchForBuffer(2),
                "the factor scratch must be one shared instance");
        assertSame(tracker.blendEquationScratchForBuffer(0), tracker.blendEquationScratchForBuffer(2),
                "the equation scratch must be one shared instance");
        assertNotSame(tracker.blendFuncScratchForBuffer(0), tracker.blendEquationScratchForBuffer(0));
    }

    @Test
    void theScratchRefillResolvesExactlyLikeTheCopyingGetters() {
        DirectGlStateTracker tracker = tracker();
        tracker.blendFuncSeparate(SRC_ALPHA, ONE_MINUS_SRC_ALPHA, ONE, ZERO);
        tracker.blendEquation(FUNC_ADD);
        tracker.blendFuncSeparatei(2, ONE, ZERO, SRC_ALPHA, ONE_MINUS_SRC_ALPHA);
        tracker.blendEquationSeparatei(2, MAX, FUNC_SUBTRACT);
        for (int buf : new int[]{0, 2, 3}) {
            assertArrayEquals(tracker.blendFuncForBuffer(buf), tracker.blendFuncScratchForBuffer(buf),
                    "factor resolution must match for buffer " + buf);
            assertArrayEquals(tracker.blendEquationForBuffer(buf),
                    tracker.blendEquationScratchForBuffer(buf),
                    "equation resolution must match for buffer " + buf);
        }
    }

    @Test
    void aRefillFullyOverwritesAndNeverExposesTheRecord() {
        DirectGlStateTracker tracker = tracker();
        tracker.blendFuncSeparate(SRC_ALPHA, ONE_MINUS_SRC_ALPHA, ONE, ZERO);
        tracker.blendFuncSeparatei(2, ONE, ZERO, SRC_ALPHA, ONE_MINUS_SRC_ALPHA);
        int[] scratch = tracker.blendFuncScratchForBuffer(2);
        assertArrayEquals(new int[]{ONE, ZERO, SRC_ALPHA, ONE_MINUS_SRC_ALPHA}, scratch);
        // Writing through the scratch must not corrupt the recorded set: the
        // record is copied in, never handed out.
        scratch[0] = 0x7FFF;
        assertArrayEquals(new int[]{ONE, ZERO, SRC_ALPHA, ONE_MINUS_SRC_ALPHA},
                tracker.blendFuncForBuffer(2), "the recorded set must survive scratch writes");
        // The next refill overwrites every slot with the newly resolved values.
        assertArrayEquals(new int[]{SRC_ALPHA, ONE_MINUS_SRC_ALPHA, ONE, ZERO},
                tracker.blendFuncScratchForBuffer(0), "a refill must fully overwrite the scratch");
    }

    @Test
    void theCopyingGettersKeepTheirCopySemantics() {
        DirectGlStateTracker tracker = tracker();
        tracker.blendFuncSeparatei(2, ONE, ZERO, SRC_ALPHA, ONE_MINUS_SRC_ALPHA);
        int[] first = tracker.blendFuncForBuffer(2);
        int[] second = tracker.blendFuncForBuffer(2);
        assertNotSame(first, second, "the copying getter must keep returning fresh copies");
        first[0] = 0x7FFF;
        assertArrayEquals(new int[]{ONE, ZERO, SRC_ALPHA, ONE_MINUS_SRC_ALPHA}, second);
    }

    @Test
    void perAttachmentBlendReadsThroughTheScratches() throws IOException {
        // Source pin (shape contract, per the header): the per-draw push must
        // resolve through the scratch forms, not the copying getters.
        String source = read(TRACKER);
        int start = source.indexOf("perAttachmentBlend()");
        int end = source.indexOf("private static boolean hasBlendExceptionAboveBufferZero", start);
        String body = source.substring(start, end);
        assertTrue(body.contains("blendFuncScratchForBuffer(buf)"),
                "perAttachmentBlend must resolve factors through the shared scratch");
        assertTrue(body.contains("blendEquationScratchForBuffer(buf)"),
                "perAttachmentBlend must resolve equations through the shared scratch");
    }
}
