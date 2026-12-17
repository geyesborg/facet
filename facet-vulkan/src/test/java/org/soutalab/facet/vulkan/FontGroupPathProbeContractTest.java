package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract for the issue #1724 font group path probe in {@link Lane2ImmediateRecorder}.
 * <p>
 * This is a source-shape contract, deliberately: the probe is a diagnostic emission inside
 * {@code closeCurrentImmediateGroupBody}, a device-bound method of a {@code final} class that CPU
 * tests cannot execute without a Vulkan device. What must not regress is the emission's shape -
 * it exists, it is gated on the existing font glyph probe token (never on by default), it is
 * restricted to format-2 (position/texture/colour) groups, it is bounded, and it carries the
 * route attribution (font run vs direct, pre-transform bake) beside the group's stored
 * model-view. If any of those change, the discrimination leg the probe exists for silently
 * loses its evidence, which is exactly what this test guards.
 */
class FontGroupPathProbeContractTest {

    @Test
    @DisplayName("the #1724 probe emits one gated, bounded, format-2-only attribution line per group close")
    void probeShape() throws IOException {
        String source = backendSource();
        int start = source.indexOf("FACET_FONT_GROUP_PATH");
        assertTrue(start >= 0, "the probe emission exists");
        String region = source.substring(Math.max(0, start - 1600), start);
        assertTrue(region.contains("FontGlyphProbe.armed()"),
                "the probe is gated on the font glyph probe, so it is off unless armed");
        assertTrue(region.contains("this.currentGroupFormatId == 2"),
                "the probe only fires for format-2 groups, the font family");
        assertTrue(region.contains("this.fontGroupPathProbeLogged < 400"),
                "the probe is bounded, so an armed leg cannot flood the log");
        String line = source.substring(start, source.indexOf(";", start));
        assertTrue(line.contains("fromFontRun=") && line.contains("this.fontRunSubmitting"),
                "the line attributes the group to the coalesced font run route or the direct route");
        assertTrue(line.contains("preTransformed=") && line.contains("this.currentGroupPreTransformed"),
                "the line records whether the group's vertices were pre-transform baked");
        assertTrue(line.contains("this.currentGroupModelView[0]") && line.contains("this.glModelView[0]"),
                "the line pairs the group's stored model-view with the live mirror at close");
    }

    @Test
    @DisplayName("the close line carries the stored array identity so it can be paired with the draw line")
    void closeLineCarriesStoredIdentity() throws IOException {
        String source = backendSource();
        int start = source.indexOf("FACET_FONT_GROUP_PATH");
        assertTrue(start >= 0, "the probe emission exists");
        String line = source.substring(start, source.indexOf(";", start));
        assertTrue(line.contains("mvIdentity=") && line.contains("System.identityHashCode(modelView)"),
                "the close line identifies the stored (post-share) model-view array, not the scratch");
    }

    @Test
    @DisplayName("the #1724 draw probe emits one gated, bounded, format-2-only line per drawn group with its route")
    void drawProbeShape() throws IOException {
        String source = backendSource();
        int start = source.indexOf("FACET_FONT_DRAW_PATH");
        assertTrue(start >= 0, "the draw probe emission exists");
        String region = source.substring(Math.max(0, start - 1600), start);
        assertTrue(region.contains("FontGlyphProbe.armed()"),
                "the draw probe is gated on the font glyph probe, so it is off unless armed");
        assertTrue(region.contains("this.fontDrawPathProbeLogged < 400"),
                "the draw probe is bounded, so an armed leg cannot flood the log");
        assertTrue(region.contains("group.formatId == 2"),
                "the draw probe only fires for format-2 groups, the font family");
        String line = source.substring(start, source.indexOf(";", start));
        assertTrue(line.contains("this.frame.frameId"),
                "the draw line carries the frame id, one half of the pairing key");
        assertTrue(line.contains("System.identityHashCode(group.modelView)"),
                "the draw line identifies the stored model-view array it read");
        assertTrue(line.contains("group.modelView[0]") && line.contains("group.modelView[5]"),
                "the draw line carries the draw-moment model-view scale");
        assertTrue(line.contains("\"batch\"") && line.contains("\"direct\""),
                "the draw line attributes the group to the batch capture route or the direct route");
    }

    private static String backendSource() throws IOException {
        Path file = findRepoFile(
                "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java");
        return Files.readString(file).replace("\r\n", "\n");
    }

    /** Test working directories differ between the module gate and a repo-root run; both shapes are tried. */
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
}
