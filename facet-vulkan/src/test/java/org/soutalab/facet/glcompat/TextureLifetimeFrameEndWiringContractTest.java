package org.soutalab.facet.glcompat;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Issue #3472: {@code GLSMTextureLifetime.onFrameEnd()} — the pass that releases deferred-deleted
 * texture storage after {@code RELEASE_DELAY_FRAMES} frames — had no production caller, so the
 * storage was held until the next {@code glGenTextures} flush instead of being returned after
 * 3 frames.
 *
 * <p>The wiring half of this contract is a source pin, and the header says so per AGENTS.md:
 * the defect is the <em>shape</em> of the production call graph (a public entry point with no
 * production caller), which no device-free execution can observe — the release pass binds the
 * deleted texture through the GL executor, so driving the real {@code onFrameEnd()} needs a
 * live GL context. The pin therefore checks that the one production frame boundary,
 * {@code ShaderManager.endFrame()} (called once per rendered frame by
 * {@code EntityRendererMixin.facet$frameEnd} at {@code updateCameraAndRender}'s return, after
 * the frame's draws), reaches {@code GLSMTextureLifetime.onFrameEnd()}.
 *
 * <p>The execution half drives the transition logic the wired entry point runs: a deferred
 * 2D name is handed to the release action only once the delay has elapsed, through the same
 * package entry points the existing lifetime tests use.
 */
class TextureLifetimeFrameEndWiringContractTest {

    private static final int TEX = 930_001;

    @AfterEach
    void resetLifetimeTables() {
        GLSMTextureLifetime.resetForTesting();
    }

    @Test
    void productionFrameBoundaryReachesTheTextureLifetimeFrameEnd() throws IOException {
        String shaderManager = read(
                "facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ffp/ShaderManager.java");
        String body = window(shaderManager, "public static void endFrame()", 1200);
        assertTrue(body.contains("GLSMTextureLifetime.onFrameEnd()"),
                "ShaderManager.endFrame() must advance the deferred texture release clock (#3472)");
    }

    @Test
    void deferredTextureIsReleasedOnlyAfterTheDelayElapses() {
        GLSMTextureLifetime.resetForTesting();
        GLSMTextureLifetime.recordTarget(TEX, GL11.GL_TEXTURE_2D);
        GLSMTextureLifetime.markDeferred(TEX);
        List<Integer> released = new ArrayList<>();

        GLSMTextureLifetime.releaseDueTextures(released::add);
        assertTrue(released.isEmpty(), "no release on the frame the delete was deferred");

        GLSMTextureLifetime.advanceFrameForTesting();
        GLSMTextureLifetime.advanceFrameForTesting();
        GLSMTextureLifetime.releaseDueTextures(released::add);
        assertTrue(released.isEmpty(), "no release before RELEASE_DELAY_FRAMES frames elapsed");

        GLSMTextureLifetime.advanceFrameForTesting();
        GLSMTextureLifetime.releaseDueTextures(released::add);
        assertEquals(List.of(TEX), released,
                "the deferred 2D name is released once the delay has elapsed");
        assertEquals(0, GLSMTextureLifetime.deferredTexturesAwaitingRelease(),
                "a released name no longer awaits release");
    }

    private static String window(String text, String anchor, int length) {
        int at = text.indexOf(anchor);
        assertTrue(at >= 0, "anchor not found: " + anchor);
        return text.substring(at, Math.min(text.length(), at + length));
    }

    private static String read(String repoRelative) throws IOException {
        return Files.readString(findRepoFile(repoRelative));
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
        throw new IllegalStateException("cannot locate " + repoRelative + " from "
                + Paths.get("").toAbsolutePath());
    }
}
