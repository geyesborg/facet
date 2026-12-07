package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract for the F2 screenshot seat: every refusal gate in
 * {@code TextureCopyService.facet$getTexImage} must name itself through
 * {@code noteGetTexImageRefusal} before returning {@code false}. A gate that answers in silence
 * leaves the caller's buffer zeroed - a black PNG with no log line - which is the failure shape a
 * player reported on 2026-12-07 and the reason the sibling {@code facet$readPixels} refusals are
 * already logged. The capture entry must likewise surface an unserved read (including the
 * no-backend case the service never sees) on its {@code FACET_GET_TEX_IMAGE_UNSERVED} line.
 */
final class TextureCopyServiceGetTexImageRefusalContractTest {

    @Test
    void everyGetTexImageRefusalNamesItsGate() throws Exception {
        String source = Files.readString(Path.of(
                "src/main/java/org/soutalab/facet/vulkan/TextureCopyService.java"));
        int start = source.indexOf("public boolean facet$getTexImage(");
        int end = source.indexOf("private int getTexImageServes;", start);
        assertTrue(start > 0 && end > start, "facet$getTexImage body must be locatable");
        String body = source.substring(start, end);
        for (String gate : new String[] {"request-shape", "no-identity", "no-image", "wait-for-idle",
                "capacity", "extent", "copy-read"}) {
            assertTrue(body.contains("noteGetTexImageRefusal(\"" + gate + "\""),
                    "facet$getTexImage must log the " + gate + " refusal gate");
        }
        assertTrue(body.contains("FACET_GET_TEX_IMAGE_REFUSED"),
                "the refusal helper must print the FACET_GET_TEX_IMAGE_REFUSED line");
    }

    @Test
    void mainColourNameFallsBackToTheFrameImage() throws Exception {
        String source = Files.readString(Path.of(
                "src/main/java/org/soutalab/facet/vulkan/TextureCopyService.java"));
        int start = source.indexOf("public boolean facet$getTexImage(");
        int end = source.indexOf("private int getTexImageServes;", start);
        assertTrue(start > 0 && end > start, "facet$getTexImage body must be locatable");
        String body = source.substring(start, end);
        assertTrue(body.contains("FACET_GET_TEX_IMAGE_WINDOW"),
                "an unplaceable read of the main framebuffer's colour texture must be served from the frame image");
        assertTrue(body.contains("framebufferColorTextureName(mainIdentity)"),
                "the fallback must be scoped to the name the main identity's attachment record carries");
    }

    @Test
    void captureEntrySurfacesUnservedReads() throws Exception {
        String source = Files.readString(Path.of(
                "src/main/java/org/soutalab/facet/glcompat/capture/DirectGlCaptureEntry.java"));
        int start = source.indexOf("void serveGetTexImage(");
        int end = source.indexOf("private static int getTexImageUnservedLogs;", start);
        assertTrue(start > 0 && end > start, "serveGetTexImage body must be locatable");
        String body = source.substring(start, end);
        assertTrue(body.contains("FACET_GET_TEX_IMAGE_UNSERVED"),
                "serveGetTexImage must log unserved reads");
        assertTrue(body.contains("no-vulkan-backend"),
                "serveGetTexImage must name the no-backend refusal");
    }
}
