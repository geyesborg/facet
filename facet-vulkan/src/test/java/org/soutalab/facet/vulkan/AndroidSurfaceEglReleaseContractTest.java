package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.lwjgl.vulkan.KHRSurface.VK_ERROR_NATIVE_WINDOW_IN_USE_KHR;
import static org.lwjgl.vulkan.VK10.VK_SUCCESS;

/**
 * Contract for the Android surface's EGL release (measured on device, 2026-12-03 12:07 run: the
 * BH-19 probe and all 166 swapchain attempts answered VK_ERROR_NATIVE_WINDOW_IN_USE_KHR, because
 * SDL created an EGLSurface on the ANativeWindow when the loader's SDL_WINDOW_OPENGL window was
 * created - SDL_androidwindow.c names that combination incompatible with
 * vkCreateAndroidSurfaceKHR). The decision is pinned as a pure function; the wiring that feeds
 * it - the property read, the release through SDL's own EGL entry points, the instrument line -
 * is pinned by source shape, the same discipline as {@link PortabilityWiringTest}, because the
 * mechanism lives inside device-bound methods.
 */
class AndroidSurfaceEglReleaseContractTest {

    private static final String SWAPCHAIN =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanSwapchain.java";

    private static String read(String repoRelative) throws IOException {
        // Windows checkouts hand the file back with CRLF endings; the pins are written against LF.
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
        throw new IllegalStateException("cannot locate " + repoRelative + " from " + Paths.get("").toAbsolutePath());
    }

    @Test
    void releaseAppliesOnlyToTheInUseResultWithALiveEglSurface() {
        assertTrue(VulkanSwapchain.androidEglReleaseApplies(VK_ERROR_NATIVE_WINDOW_IN_USE_KHR, 0x1234L, false),
                "the in-use result with an EGL surface present is the one shape the release answers");
        assertFalse(VulkanSwapchain.androidEglReleaseApplies(VK_SUCCESS, 0x1234L, false),
                "a created surface needs no release");
        assertFalse(VulkanSwapchain.androidEglReleaseApplies(-1000000000, 0x1234L, false),
                "an unrelated failure (VK_ERROR_INITIALIZATION_FAILED) must not destroy the EGL surface");
        assertFalse(VulkanSwapchain.androidEglReleaseApplies(VK_ERROR_NATIVE_WINDOW_IN_USE_KHR, 0L, false),
                "with no EGL surface there is nothing to release - the holder is someone else");
        assertFalse(VulkanSwapchain.androidEglReleaseApplies(VK_ERROR_NATIVE_WINDOW_IN_USE_KHR, 0x1234L, true),
                "a surface already destroyed is not destroyed twice (the property keeps the stale handle)");
    }

    @Test
    void androidBranchReadsSdlEglSurfaceAndReleasesBeforeRetrying() throws IOException {
        String source = read(SWAPCHAIN);
        assertTrue(source.contains("\"SDL.window.android.surface\""),
                "the Android branch must read SDL's own EGLSurface handle from the window properties");
        assertTrue(source.contains("androidEglReleaseApplies(firstResult, sdlEglSurface, androidEglSurfaceDestroyed)"),
                "the creation must consult the pinned release decision with the first attempt's result");
        int firstCreation = source.indexOf("int firstResult = KHRAndroidSurface.vkCreateAndroidSurfaceKHR");
        int release = source.indexOf("release = releaseSdlEglSurface(sdlEglSurface);");
        assertTrue(firstCreation >= 0 && release > firstCreation,
                "the release answers the first creation's result - it is not run speculatively before it");
        assertTrue(source.contains("SDL_EGL_GetProcAddress(\"eglDestroySurface\")"),
                "the destroy must go through the EGL entry points SDL itself loaded");
        assertTrue(source.contains("SDL_EGL_GetProcAddress(\"eglMakeCurrent\")"),
                "the surface must be unbound before the destroy, or the deletion only pends");
    }

    @Test
    void androidAttemptIsInstrumented() throws IOException {
        String source = read(SWAPCHAIN);
        assertTrue(source.contains("FACET_SURFACE_ANDROID nativeWindow="),
                "every Android surface attempt must leave the FACET_SURFACE_ANDROID line");
        assertTrue(source.contains("\" firstResult=\" + firstResult + \" eglRelease=\" + release + \" retryResult=\" + retry"),
                "the line must carry the first result, the release summary and the retry result verbatim, "
                        + "so a still-in-use window after a successful release names a different holder");
    }
}
