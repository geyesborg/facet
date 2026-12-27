package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Shape contract for #6515: {@code Lane2ImmediateRecorder.facet$gameClear} resolves the target identity -
 * including the raw-GL framebuffer fallback through its colour texture - and takes the main/zero-target early
 * return before it reads the clear colour or allocates the per-clear {@code float[4]} and {@code QueuedClear}.
 * <p>
 * The allocation ordering is itself the contract, and it is not observable through the production getters:
 * {@link FramebufferClearState#clearColor(float[])} is a plain field read, so a main-target call is behaviourally
 * identical whether or not it allocated first. This is therefore a documented source-shape pin per AGENTS.md;
 * the shape pinned is that the early return sits ahead of every clear-colour read and {@code QueuedClear.issued}
 * site in the method body.
 */
class GameClearMainRouteAllocationContractTest {

    private static final String RECORDER =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java";

    @Test
    void mainIdentityEarlyReturnPrecedesClearColourReadAndQueuedClearAllocation() throws IOException {
        String source = Files.readString(findRepoFile(RECORDER), StandardCharsets.UTF_8)
                .replace("\r\n", "\n");
        String signature = "public void facet$gameClear(int mask, int drawFbo)";
        int start = source.indexOf(signature);
        assertTrue(start >= 0, "facet$gameClear is present");
        int end = source.indexOf("\n    /** Drain any active deferred worker", start);
        assertTrue(end > start, "facet$gameClear body is delimited");
        String body = source.substring(start, end);

        int resolved = body.indexOf("long resolved = drawFbo <= 0 ? Long.MIN_VALUE");
        int debugBlock = body.indexOf("[Facet] FACET_GAME_CLEAR");
        int rawGlFallback = body.indexOf("facet$framebufferIdentityForColorTexture(colorTexture)");
        int earlyReturn = body.indexOf(
                "if (identity == 0L || identity == this.targetRegistry.mainIdentity()) {");
        int rgba = body.indexOf("float[] rgba = new float[4];");
        int issued = body.indexOf("QueuedClear issued = QueuedClear.issued(");

        assertTrue(resolved >= 0, "facet$gameClear resolves the target identity first");
        assertTrue(debugBlock > resolved && debugBlock < rawGlFallback,
                "the FACET_GAME_CLEAR diagnostic stays before the fallback, as before this change");
        assertTrue(rawGlFallback > resolved && rawGlFallback < earlyReturn,
                "the raw-GL colour-texture fallback resolves before the main/zero-target early return");
        assertTrue(earlyReturn > rawGlFallback,
                "the main/zero-target early return follows target resolution");
        assertTrue(rgba > earlyReturn && issued > earlyReturn,
                "the main/zero-target early return precedes the clear colour read and QueuedClear allocation");
    }

    private static Path findRepoFile(String repoRelative) {
        Path direct = Path.of(repoRelative);
        if (Files.isRegularFile(direct)) {
            return direct;
        }
        Path fromModule = Path.of("..").resolve(repoRelative);
        if (Files.isRegularFile(fromModule)) {
            return fromModule;
        }
        throw new IllegalStateException(
                "cannot locate " + repoRelative + " from " + Path.of("").toAbsolutePath());
    }
}
