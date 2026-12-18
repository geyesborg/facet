package org.soutalab.facet.impl.font;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract for the #1724 FontGlyphProbe DIRECT capture reachability fix.
 * <p>
 * The 2158 leg got zero DIRECT records because the DIRECT capture call sat in
 * {@code FacetFontGlyphCapture.submit()} after the buffered branch's {@code return}: ordinary
 * glyphs buffer in the fast paths ({@code bufferQuad}) or the window path's buffered branch and
 * returned before reaching it. The fix places the capture on the buffered path side so every
 * buffered glyph is recorded on the capture side (in addition to the coalesced run's FONT_RUN
 * records), and keeps the per-glyph fallback covered exactly once.
 * <p>
 * Source-shape contract deliberately: the capture helper calls instance-bound
 * {@code VulkanBackendAdapter.facet$mirroredProjection()/facet$mirroredModelView()} on a
 * GPU-backed object, and the probe token is a class-load-time flag. What must not regress is
 * the placement and gating of the call sites, which a source shape can pin deterministically.
 */
class FontGlyphDirectCaptureContractTest {

    @Test
    void directCaptureFiresFromTheBufferedPathInBufferQuad() throws Exception {
        String source = source();
        int start = source.indexOf("private static boolean bufferQuad(");
        assertTrue(start >= 0, "bufferQuad exists");
        int end = source.indexOf("private static void emitVertex", start);
        assertTrue(end > start, "bufferQuad region ends at emitVertex");
        String body = source.substring(start, end);
        int call = body.indexOf("captureDirectProbe(backend, texture, packed,");
        int ret = body.indexOf("return true;");
        assertTrue(call >= 0, "bufferQuad records the DIRECT capture on the buffered path");
        assertTrue(ret > call, "the capture is reached before the successful buffered return");
    }

    @Test
    void directCaptureFiresBeforeTheBufferedBranchReturnInSubmit() throws Exception {
        String source = source();
        int branch = source.indexOf("// The buffered path: write the quad");
        assertTrue(branch >= 0, "the submit() buffered branch exists");
        int ret = source.indexOf("return;", branch);
        String region = source.substring(branch, ret);
        assertTrue(region.contains("captureDirectProbe(backend, texture, packed,"),
                "the inline buffered window path records the DIRECT capture before returning");
        int after = source.indexOf("boolean taken;", ret);
        assertTrue(after > ret, "the per-glyph fallback submission follows the buffered branch");
    }

    @Test
    void directCaptureIsGatedArmedAndStillCoversThePerGlyphFallbackOnce() throws Exception {
        String source = source();
        int helper = source.indexOf("private static void captureDirectProbe(");
        assertTrue(helper >= 0, "the DIRECT capture helper exists");
        int helperEnd = source.indexOf("private static void submit()", helper);
        String helperBody = source.substring(helper, helperEnd);
        assertTrue(helperBody.contains("FontGlyphProbe.armed()"),
                "the DIRECT capture is off unless the probe token is armed");
        assertTrue(helperBody.contains("VulkanBackendAdapter"),
                "the DIRECT capture only records when a Vulkan backend is installed");
        assertTrue(helperBody.contains("FontGlyphProbe.Route.DIRECT"),
                "the helper records on the DIRECT route");
        assertTrue(helperBody.contains("currentGlyphPath()"),
                "each record carries the glyph sub-path attribution");
        assertTrue(helperBody.contains("facet$mirroredProjection()")
                        && helperBody.contains("facet$mirroredModelView()"),
                "each record carries the live mirrored projection/model-view");

        int occurrences = 0;
        int at = 0;
        while ((at = source.indexOf("Route.DIRECT", at)) >= 0) {
            occurrences++;
            at += "Route.DIRECT".length();
        }
        assertEquals(1, occurrences,
                "all DIRECT captures go through the single gated helper (no stale second call site)");
        int calls = 0;
        at = 0;
        while ((at = source.indexOf("captureDirectProbe(backend", at)) >= 0) {
            calls++;
            at += "captureDirectProbe(backend".length()();
        }
        assertEquals(3, calls,
                "three call sites: bufferQuad, submit's buffered branch, and the per-glyph fallback");
    }

    private static String source() throws Exception {
        Path file = Path.of("forge122/src/main/java/org/soutalab/facet/impl/font/FacetFontGlyphCapture.java");
        if (!Files.exists(file)) {
            file = Path.of("../forge122/src/main/java/org/soutalab/facet/impl/font/FacetFontGlyphCapture.java");
        }
        if (!Files.exists(file)) {
            file = Path.of("src/main/java/org/soutalab/facet/impl/font/FacetFontGlyphCapture.java");
        }
        return Files.readString(file, StandardCharsets.UTF_8);
    }
}
