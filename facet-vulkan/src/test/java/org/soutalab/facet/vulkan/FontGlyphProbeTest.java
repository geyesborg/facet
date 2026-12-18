package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract of the #1179 font glyph probe's pure math (q-facet-v040-1375): the device-pixel
 * transform and the atlas texel crop are what the leg's numeric separation stands on, so
 * they are pinned here by executing the production code path on known matrices. The
 * device half (append hook, mirror readback crop, presented crop) is exercised by the leg.
 */
class FontGlyphProbeTest {

    private static final float[] IDENTITY = {
            1, 0, 0, 0,
            0, 1, 0, 0,
            0, 0, 1, 0,
            0, 0, 0, 1};

    /** Orthographic projection mapping x in [0, 854] and y in [0, 480] (y down in GUI space) to NDC. */
    private static float[] guiOrtho() {
        float[] p = new float[16];
        p[0] = 2.0F / 854.0F;
        p[5] = -2.0F / 480.0F;
        p[10] = -1.0F;
        p[12] = -1.0F;
        p[13] = 1.0F;
        p[15] = 1.0F;
        return p;
    }

    @Test
    void devicePositionMapsGuiVertexToFramebufferPixels() {
        // GUI vertex (427, 240) is the centre of an 854x480 GUI space; on a 1920x1080
        // framebuffer (scale factor 2.25 in x, 2.25 in y for this fixture) it must land
        // at the framebuffer centre, and the mapping must keep fractional phases visible
        // rather than rounding them away - the phase is the measured quantity.
        float[] d = FontGlyphProbe.devicePosition(guiOrtho(), IDENTITY, 427.0F, 240.0F, 0.0F,
                new int[]{1920, 1080});
        assertEquals(0.0F, d[0], 1.0e-6F);
        assertEquals(0.0F, d[1], 1.0e-6F);
        assertEquals(960.0F, d[2], 1.0e-3F);
        assertEquals(540.0F, d[3], 1.0e-3F);

        float[] fractional = FontGlyphProbe.devicePosition(guiOrtho(), IDENTITY, 100.5F, 10.25F, 0.0F,
                new int[]{1920, 1080});
        assertTrue(Math.abs(fractional[2] - Math.round(fractional[2])) > 0.01F,
                "fractional device-pixel phase must survive: " + fractional[2]);
    }

    @Test
    void devicePositionWithoutFramebufferSizeReportsNdcOnly() {
        float[] d = FontGlyphProbe.devicePosition(guiOrtho(), IDENTITY, 0.0F, 0.0F, 0.0F, null);
        assertEquals(-1.0F, d[0], 1.0e-6F);
        assertEquals(1.0F, d[1], 1.0e-6F);
        assertTrue(Float.isNaN(d[2]) && Float.isNaN(d[3]));
    }

    @Test
    void texelRectConvertsAtlasUvQuadToTexels() {
        float[] uvs = {0.25F, 0.5F, 0.5F, 0.5F, 0.5F, 0.75F, 0.25F, 0.75F};
        float[] rect = FontGlyphProbe.texelRect(uvs, 4, new int[]{3840, 3968});
        assertArrayEquals(new float[]{960.0F, 1984.0F, 1920.0F, 2976.0F}, rect, 1.0e-3F);
        assertNull(FontGlyphProbe.texelRect(uvs, 4, null));
    }

    @Test
    void localQuadRangeReportsSubmittedVertexExtents() {
        // One glyph quad in vanilla strip order: (x, y), (x, y+7.99), (x+w, y), (x+w, y+7.99).
        float[] positions = {10.0F, 20.0F, 0.0F, 10.0F, 27.99F, 0.0F, 15.5F, 20.0F, 0.0F, 15.5F, 27.99F, 0.0F};
        assertArrayEquals(new float[]{10.0F, 20.0F, 15.5F, 27.99F},
                FontGlyphProbe.localQuadRange(positions, 4), 1.0e-6F);
        assertNull(FontGlyphProbe.localQuadRange(positions, 0));
        assertNull(FontGlyphProbe.localQuadRange(null, 4));
    }

    @Test
    void translationCheckMatchesThePreregShadowOffsetExactly() {
        // The #1724 PREREG pair: the foreground quad and its shadow, which vanilla draws as
        // the same string at (+1, +1). A faithful pair is a pure (+1, +1) translation; a
        // width divergence (the atlas fast path's differing glyph-width formula) is not.
        float[] foreground = {10.0F, 20.0F, 15.5F, 27.99F};
        float[] shadow = {11.0F, 21.0F, 16.5F, 28.99F};
        float[] shadowWider = {11.0F, 21.0F, 16.48F, 28.99F};
        assertTrue(FontGlyphProbe.isTranslationOf(foreground, shadow, 1.0F, 1.0F));
        assertTrue(!FontGlyphProbe.isTranslationOf(foreground, shadowWider, 1.0F, 1.0F));
        assertTrue(!FontGlyphProbe.isTranslationOf(foreground, null, 1.0F, 1.0F));
    }

    @Test
    void glyphPathAttributionIsThreadLocalAndDefaultsToUnknown() {
        assertEquals(FontGlyphProbe.GlyphPath.UNKNOWN, FontGlyphProbe.currentGlyphPath());
        FontGlyphProbe.noteGlyphPath(FontGlyphProbe.GlyphPath.ATLAS);
        assertEquals(FontGlyphProbe.GlyphPath.ATLAS, FontGlyphProbe.currentGlyphPath());
        FontGlyphProbe.noteGlyphPath(null);
        assertEquals(FontGlyphProbe.GlyphPath.UNKNOWN, FontGlyphProbe.currentGlyphPath());
    }

    @Test
    void outputFileNameIsUniquePerRunAndHonoursTheStagedRunId() {
        // The 2158 leg's probe file mixed an older generation's rows into the evidence
        // because every run appended to one fixed name. The staged run id wins when
        // present; otherwise the class-load time separates two JVM runs.
        assertEquals("font-glyph-probe-leg2160.tsv", FontGlyphProbe.outputFileName("leg2160", 123L));
        assertEquals("font-glyph-probe-123.tsv", FontGlyphProbe.outputFileName(null, 123L));
        assertEquals("font-glyph-probe-123.tsv", FontGlyphProbe.outputFileName("  ", 123L));
        assertTrue(!FontGlyphProbe.outputFileName(null, 123L)
                .equals(FontGlyphProbe.outputFileName(null, 456L)));
    }

    @Test
    void routeLimitAppliesPerRouteSoNeitherPassStarvesTheOther() {
        // With a shared counter the FONT_RUN route consumed all 8 slots of the 2158 leg
        // and no DIRECT record existed to pair against. Each route gets the full limit.
        assertTrue(FontGlyphProbe.withinRouteLimit(0, 8));
        assertTrue(FontGlyphProbe.withinRouteLimit(7, 8));
        assertTrue(!FontGlyphProbe.withinRouteLimit(8, 8));
    }

    @Test
    void formatColorKeepsSubmissionOrderAndComponents() {
        // Splash foreground yellow (1, 1, 0) against its dark shadow: the colour field is
        // what attributes a captured quad to one pass or the other.
        assertEquals("1.0,1.0,0.0,1.0", FontGlyphProbe.formatColor(1.0F, 1.0F, 0.0F, 1.0F));
        assertEquals("0.25,0.5,0.75,0.5", FontGlyphProbe.formatColor(0.25F, 0.5F, 0.75F, 0.5F));
    }

    @Test
    void parseSizeAcceptsOnlyPositiveWxH() {
        assertArrayEquals(new int[]{1920, 1080}, FontGlyphProbe.parseSize("1920x1080"));
        assertNull(FontGlyphProbe.parseSize(null));
        assertNull(FontGlyphProbe.parseSize("1920"));
        assertNull(FontGlyphProbe.parseSize("0x1080"));
        assertNull(FontGlyphProbe.parseSize("axb"));
    }
}
