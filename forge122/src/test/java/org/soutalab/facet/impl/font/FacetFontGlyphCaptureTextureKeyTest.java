package org.soutalab.facet.impl.font;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.vulkan.FacetBackend;
import org.soutalab.facet.vulkan.FacetBackends;
import org.soutalab.facet.vulkan.lane2.Lane2StateMirror;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Contract for BH21-1: the capture's buffered segment is keyed by texture as well as by colour.
 * <p>
 * The segment's quads carry their colour in the vertex bytes but their texture only in the run key the backend
 * reads from live state at append time, so a segment that spans a font texture rebind is drawn sampling the last
 * glyph's texture with every glyph's UVs. These tests drive the capture's fast paths against a recording backend
 * (whose per-quad fallback submission makes each flushed segment visible as one call per quad) and pin the three
 * shapes: a rebind inside one string splits the segment, same-texture runs still coalesce across fast paths, and
 * the pre-existing flush triggers (colour change, out-of-family window glyph, pass end) are unchanged.
 */
class FacetFontGlyphCaptureTextureKeyTest {

    /** A backend that takes every batch and remembers the vertex count of each submission, in order. */
    private static final class RecordingBackend implements FacetBackend {
        final List<Integer> submissions = new ArrayList<>();

        @Override
        public String getName() {
            return "recording";
        }

        @Override
        public void updateTimings() {
        }

        @Override
        public String getTransferQueueDebugString() {
            return "";
        }

        @Override
        public void delete() {
        }

        @Override
        public boolean submitImmediateBatch(Object vertexFormat, int vertexStride, int formatId,
                long vertexAddress, int vertexCount, int drawMode) {
            submissions.add(Integer.valueOf(vertexCount));
            return true;
        }
    }

    private static final int SHEET = 101;
    private static final int PAGE0 = 202;

    private RecordingBackend backend;
    private int[] charWidth;
    private byte[] glyphWidth;

    @BeforeEach
    void setUp() {
        // Drain anything a previous test in this JVM left in the segment, then install the recording backend.
        FacetFontGlyphCapture.flushBufferedQuads(null);
        backend = new RecordingBackend();
        FacetBackends.install(backend);
        charWidth = new int[256];
        Arrays.fill(charWidth, 6);
        glyphWidth = new byte[256];
        glyphWidth['©'] = 0x08;
        FacetFontGlyphCapture.currentColor(1.0F, 1.0F, 1.0F, 1.0F);
        bind(SHEET);
    }

    @AfterEach
    void tearDown() {
        FacetFontGlyphCapture.endRenderString();
        FacetBackends.install(null);
    }

    /**
     * Publishes a bind the way the bind hooks do. The witness every reader shares is mode-shaped, exactly as in
     * {@code GlStateManagerMixin.facet$bindTexture}: in single-table mode the hooks publish only to
     * {@code RenderStateTable} (the mirror register is written from the table at adoption time, never by a bind),
     * while in legacy mode they publish to the mirror register.
     */
    private static void bind(int texture) {
        if (org.soutalab.facet.vulkan.lane2.RenderStateTable.SINGLE_TABLE) {
            org.soutalab.facet.vulkan.lane2.RenderStateTable.current().bindTexture(texture);
        } else {
            Lane2StateMirror.current().bindTexture(texture);
        }
    }

    @Test
    void rebindSeatFlushSplitsTheSegmentBeforeTheBind() {
        FacetFontGlyphCapture.fastDefaultGlyph(charWidth, 0.0F, 0.0F, 'A', false);
        FacetFontGlyphCapture.fastDefaultGlyph(charWidth, 10.0F, 0.0F, 'B', false);
        assertEquals(List.of(), backend.submissions,
                "both sheet glyphs are still buffered in one segment");

        // The mixin seat's call, issued while the sheet is still the bound texture.
        FacetFontGlyphCapture.flushBeforeFontTextureRebind();
        assertEquals(List.of(4, 4), backend.submissions,
                "the segment is handed over as its two quads before the rebind");

        bind(PAGE0);
        FacetFontGlyphCapture.fastUnicodeGlyph(glyphWidth, 20.0F, 0.0F, '©', false);
        assertEquals(List.of(4, 4), backend.submissions,
                "the page-0 glyph starts a fresh segment instead of joining the sheet's");

        FacetFontGlyphCapture.endRenderString();
        assertEquals(List.of(4, 4, 4), backend.submissions,
                "the pass-end flush hands the page-0 glyph over on its own");
    }

    @Test
    void textureKeySplitsTheSegmentEvenWithoutTheSeatFlush() {
        FacetFontGlyphCapture.fastDefaultGlyph(charWidth, 0.0F, 0.0F, 'A', false);
        FacetFontGlyphCapture.fastDefaultGlyph(charWidth, 10.0F, 0.0F, 'B', false);
        assertEquals(List.of(), backend.submissions);

        // A bind that reached the unit by another route: the capture's own key check is the safety net, so the
        // incoming glyph must not be folded into the sheet segment.
        bind(PAGE0);
        FacetFontGlyphCapture.fastUnicodeGlyph(glyphWidth, 20.0F, 0.0F, '©', false);
        assertEquals(List.of(4, 4), backend.submissions,
                "the sheet segment is flushed before the page-0 glyph is buffered");

        FacetFontGlyphCapture.endRenderString();
        assertEquals(List.of(4, 4, 4), backend.submissions);
    }

    @Test
    void sameTextureRunsCoalesceAcrossFastPaths() {
        FacetFontGlyphCapture.fastDefaultGlyph(charWidth, 0.0F, 0.0F, 'A', false);
        FacetFontGlyphCapture.fastUnicodeGlyph(glyphWidth, 10.0F, 0.0F, '©', false);
        FacetFontGlyphCapture.fastDefaultGlyph(charWidth, 20.0F, 0.0F, 'B', false);
        assertEquals(List.of(), backend.submissions,
                "one bound texture and one colour: all three fast-path glyphs share the segment");

        FacetFontGlyphCapture.endRenderString();
        assertEquals(List.of(4, 4, 4), backend.submissions,
                "the single segment is handed over once, at pass end");
    }

    @Test
    void colourChangeStillSplitsTheSegment() {
        FacetFontGlyphCapture.fastDefaultGlyph(charWidth, 0.0F, 0.0F, 'A', false);
        assertEquals(List.of(), backend.submissions);

        FacetFontGlyphCapture.currentColor(1.0F, 0.0F, 0.0F, 1.0F);
        FacetFontGlyphCapture.fastDefaultGlyph(charWidth, 10.0F, 0.0F, 'B', false);
        assertEquals(List.of(4), backend.submissions,
                "the colour change flushes the first glyph before the second is buffered");

        FacetFontGlyphCapture.endRenderString();
        assertEquals(List.of(4, 4), backend.submissions);
    }

    @Test
    void outOfFamilyWindowGlyphStillFlushesTheSegmentFirst() {
        FacetFontGlyphCapture.fastDefaultGlyph(charWidth, 0.0F, 0.0F, 'A', false);
        assertEquals(List.of(), backend.submissions);

        // A window-path unicode glyph (the immediate hooks, as vanilla's body drives them): the segment goes out
        // first, then the glyph takes the per-glyph path itself.
        FacetFontGlyphCapture.openWindow(true);
        FacetFontGlyphCapture.immediateBegin(5);
        for (int i = 0; i < 4; i++) {
            FacetFontGlyphCapture.immediateTexCoord(0.0F, 0.0F);
            FacetFontGlyphCapture.immediateVertex(30.0F + i, 0.0F, 0.0F);
        }
        FacetFontGlyphCapture.immediateEnd();
        FacetFontGlyphCapture.closeWindow();
        assertEquals(List.of(4, 4), backend.submissions,
                "segment quad first, window glyph second, both before pass end");

        FacetFontGlyphCapture.endRenderString();
        assertEquals(List.of(4, 4), backend.submissions,
                "nothing remains for the pass-end flush");
    }
}
