package org.soutalab.facet.core.nativecomp;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * {@code screenCropInto} trusted its screen size and destination. A
 * negative width or height produced a negative crop extent the composite
 * push buffer would carry as a flipped crop, and a null or one-slot
 * destination failed unnamed — the one-slot case after the first
 * component had already been written into the caller's scratch. The sole
 * producer ({@code PanoramaVulkanSink}'s composite record) passes its
 * {@code float[2]} scratch and the real screen size; a zero size stays
 * legal, as the scratch contract test pins.
 */
class NativePanoramaPlanScreenCropGuardContractTest {

    @Test
    void aNegativeScreenSizeIsRefusedByNameBeforeAnyWrite() {
        float[] out = {9.0f, 8.0f};
        IllegalArgumentException wide = assertThrows(IllegalArgumentException.class,
                () -> NativePanoramaPlan.screenCropInto(-1920, 1080, out));
        assertTrue(wide.getMessage().contains("negative screen size"), wide.getMessage());
        IllegalArgumentException tall = assertThrows(IllegalArgumentException.class,
                () -> NativePanoramaPlan.screenCropInto(1920, -1080, out));
        assertTrue(tall.getMessage().contains("negative screen size"), tall.getMessage());
        assertArrayEquals(new float[] {9.0f, 8.0f}, out,
                "a refused size must not touch the caller's scratch");
        assertThrows(IllegalArgumentException.class,
                () -> NativePanoramaPlan.screenCrop(-1, 1080));
    }

    @Test
    void aNullOrShortDestinationIsRefusedByNameBeforeAnyWrite() {
        IllegalArgumentException nullOut = assertThrows(IllegalArgumentException.class,
                () -> NativePanoramaPlan.screenCropInto(1920, 1080, null));
        assertTrue(nullOut.getMessage().contains("destination"), nullOut.getMessage());

        float[] shortOut = {9.0f};
        IllegalArgumentException shortEx = assertThrows(IllegalArgumentException.class,
                () -> NativePanoramaPlan.screenCropInto(1920, 1080, shortOut));
        assertTrue(shortEx.getMessage().contains("destination"), shortEx.getMessage());
        assertArrayEquals(new float[] {9.0f}, shortOut,
                "a refused destination must not receive a partial crop");
    }

    @Test
    void realAndZeroSizesKeepTheirCrop() {
        float[] out = {9.0f, 8.0f};
        assertArrayEquals(NativePanoramaPlan.screenCrop(1920, 1080),
                NativePanoramaPlan.screenCropInto(1920, 1080, out));
        assertTrue(out[0] > 0.0f && out[1] > 0.0f);
        assertArrayEquals(new float[] {0.0f, 0.0f},
                NativePanoramaPlan.screenCropInto(0, 0, out));
    }
}
