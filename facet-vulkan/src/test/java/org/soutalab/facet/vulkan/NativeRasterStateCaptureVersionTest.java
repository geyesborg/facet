package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The version contract the GUI-section group-open capture dedupe depends on.
 * <p>
 * {@code Lane2ImmediateRecorder.facet$captureOfferClipOffsetBlend} re-serves its previous capture
 * inside the GUI section when {@link NativeRasterState#version()} is unchanged, which is exact only
 * if every setter whose value that capture reads moves the version on an actual change - and does
 * not move it on a write of the value already held, which would make the dedupe never hit. The
 * blend-colour, stencil and depth-range setters already bumped the version; this suite pins the
 * scissor and polygon-offset setters, which did not.
 */
class NativeRasterStateCaptureVersionTest {
    private final NativeRasterState raster = NativeRasterState.current();

    @AfterEach
    void restoreTouchedState() {
        this.raster.scissorTest(false);
        this.raster.scissor(0, 0, 1280, 720);
        this.raster.polygonOffsetFillEnabled(false);
        this.raster.polygonOffsetLineEnabled(false);
        this.raster.polygonOffsetPointEnabled(false);
        this.raster.polygonOffset(0.0f, 0.0f);
    }

    @Test
    void scissorWritesMoveTheVersionOnlyOnChange() {
        this.raster.scissor(10, 20, 300, 200);
        long before = this.raster.version();
        this.raster.scissor(10, 20, 300, 200);
        assertEquals(before, this.raster.version(), "an unchanged scissor rectangle must not move the version");
        this.raster.scissor(10, 20, 300, 201);
        assertTrue(this.raster.version() > before, "a moved scissor rectangle must move the version");
        before = this.raster.version();
        this.raster.scissorTest(this.raster.scissorTest());
        assertEquals(before, this.raster.version(), "an unchanged scissor enable must not move the version");
        this.raster.scissorTest(!this.raster.scissorTest());
        assertTrue(this.raster.version() > before, "a toggled scissor enable must move the version");
    }

    @Test
    void polygonOffsetWritesMoveTheVersionOnlyOnChange() {
        this.raster.polygonOffset(1.5f, -2.0f);
        long before = this.raster.version();
        this.raster.polygonOffset(1.5f, -2.0f);
        assertEquals(before, this.raster.version(), "an unchanged polygon offset must not move the version");
        this.raster.polygonOffset(1.5f, -3.0f);
        assertTrue(this.raster.version() > before, "a moved polygon offset must move the version");
        before = this.raster.version();
        this.raster.polygonOffsetFillEnabled(this.raster.polygonOffsetFillEnabled());
        assertEquals(before, this.raster.version(), "an unchanged fill enable must not move the version");
        this.raster.polygonOffsetFillEnabled(!this.raster.polygonOffsetFillEnabled());
        assertTrue(this.raster.version() > before, "a toggled fill enable must move the version");
        before = this.raster.version();
        this.raster.polygonOffsetLineEnabled(!this.raster.polygonOffsetLineEnabled());
        assertTrue(this.raster.version() > before, "a toggled line enable must move the version");
        before = this.raster.version();
        this.raster.polygonOffsetPointEnabled(!this.raster.polygonOffsetPointEnabled());
        assertTrue(this.raster.version() > before, "a toggled point enable must move the version");
    }
}
