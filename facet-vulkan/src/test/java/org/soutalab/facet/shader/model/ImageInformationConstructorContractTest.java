package org.soutalab.facet.shader.model;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The {@code image.<name>} parser only ever stores a positive depth with
 * either positive absolute width/height or finite positive relative
 * scales (the unused pair as 0/0 or 1.0/1.0), log-and-dropping the rest;
 * the record itself refuses the rest, naming the field, so direct
 * construction cannot freeze a declaration the parser would have dropped.
 */
class ImageInformationConstructorContractTest {

    private static ImageInformation absolute(int width, int height, int depth) {
        return new ImageInformation("img", "sampler", TextureType.TEXTURE_2D, PixelFormat.RGBA,
                InternalTextureFormat.RGBA16F, PixelType.FLOAT, width, height, depth, false, false, 1.0f, 1.0f);
    }

    private static ImageInformation relative(float relativeWidth, float relativeHeight, int depth) {
        return new ImageInformation("img", "sampler", TextureType.TEXTURE_3D, PixelFormat.RGBA,
                InternalTextureFormat.RGBA16F, PixelType.FLOAT, 0, 0, depth, false, true,
                relativeWidth, relativeHeight);
    }

    @Test
    void parserShapesStayAccepted() {
        assertEquals(64, absolute(64, 32, 1).width());
        assertEquals(0.5f, relative(0.5f, 0.25f, 16).relativeWidth());
        // Relative scales above 1.0 stay accepted, as the parser accepts them.
        assertEquals(2.0f, relative(2.0f, 1.5f, 1).relativeWidth());
    }

    @Test
    void nonPositiveAbsoluteExtentsRefuseNamingTheField() {
        assertField("width", () -> absolute(0, 512, 1));
        assertField("height", () -> absolute(512, -1, 1));
        assertField("depth", () -> absolute(64, 64, 0));
    }

    @Test
    void nonFiniteOrNonPositiveRelativeScalesRefuseNamingTheField() {
        assertField("relativeWidth", () -> relative(0.0f, 0.5f, 1));
        assertField("relativeHeight", () -> relative(0.5f, -0.5f, 16));
        assertField("relativeWidth", () -> relative(Float.NaN, 0.5f, 1));
        assertField("relativeHeight", () -> relative(0.5f, Float.POSITIVE_INFINITY, 1));
        assertField("depth", () -> relative(0.5f, 0.5f, -16));
    }

    private static void assertField(String field, Runnable construction) {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, construction::run);
        assertTrue(e.getMessage().startsWith(field + " "), e.getMessage());
    }
}
