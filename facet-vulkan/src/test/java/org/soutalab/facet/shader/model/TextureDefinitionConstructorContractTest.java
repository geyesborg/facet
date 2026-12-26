package org.soutalab.facet.shader.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * The {@code shaders.properties} texture parser already refuses an empty
 * path, unknown type/format tokens and non-positive sizes, dropping the
 * directive; the {@link TextureDefinition} constructors froze those same
 * shapes when built directly, surfacing later as unnamed failures at
 * texture creation. The constructors now refuse them naming the field,
 * while every shape the parser produces (including the 1D form's 0/0 and
 * the 2D form's 0 sizeZ) stays accepted.
 */
class TextureDefinitionConstructorContractTest {

    private static TextureDefinition.RawDefinition raw(String path, TextureType target,
            InternalTextureFormat internalFormat, int sizeX, int sizeY, int sizeZ,
            PixelFormat format, PixelType pixelType) {
        return new TextureDefinition.RawDefinition(path, target, internalFormat,
                sizeX, sizeY, sizeZ, format, pixelType);
    }

    private static TextureDefinition.RawDefinition ordinary() {
        return raw("textures/noise.raw", TextureType.TEXTURE_2D,
                InternalTextureFormat.RGBA8, 64, 32, 0,
                PixelFormat.RGBA, PixelType.UNSIGNED_BYTE);
    }

    @Test
    void nullAndEmptyPathsAreRefusedNamingTheField() {
        NullPointerException png = assertThrows(NullPointerException.class,
                () -> new TextureDefinition.PNGDefinition(null));
        assertTrue(png.getMessage().contains("name"), png.getMessage());
        IllegalArgumentException emptyPng = assertThrows(IllegalArgumentException.class,
                () -> new TextureDefinition.PNGDefinition(""));
        assertTrue(emptyPng.getMessage().contains("name"), emptyPng.getMessage());
        NullPointerException rawNull = assertThrows(NullPointerException.class,
                () -> raw(null, TextureType.TEXTURE_2D, InternalTextureFormat.RGBA8,
                        64, 32, 0, PixelFormat.RGBA, PixelType.UNSIGNED_BYTE));
        assertTrue(rawNull.getMessage().contains("path"), rawNull.getMessage());
        IllegalArgumentException rawEmpty = assertThrows(IllegalArgumentException.class,
                () -> raw("", TextureType.TEXTURE_2D, InternalTextureFormat.RGBA8,
                        64, 32, 0, PixelFormat.RGBA, PixelType.UNSIGNED_BYTE));
        assertTrue(rawEmpty.getMessage().contains("path"), rawEmpty.getMessage());
    }

    @Test
    void nullEnumsAreRefusedNamingTheField() {
        assertTrue(assertThrows(NullPointerException.class,
                () -> raw("a.raw", null, InternalTextureFormat.RGBA8,
                        64, 32, 0, PixelFormat.RGBA, PixelType.UNSIGNED_BYTE))
                .getMessage().contains("target"));
        assertTrue(assertThrows(NullPointerException.class,
                () -> raw("a.raw", TextureType.TEXTURE_2D, null,
                        64, 32, 0, PixelFormat.RGBA, PixelType.UNSIGNED_BYTE))
                .getMessage().contains("internalFormat"));
        assertTrue(assertThrows(NullPointerException.class,
                () -> raw("a.raw", TextureType.TEXTURE_2D, InternalTextureFormat.RGBA8,
                        64, 32, 0, null, PixelType.UNSIGNED_BYTE))
                .getMessage().contains("format"));
        assertTrue(assertThrows(NullPointerException.class,
                () -> raw("a.raw", TextureType.TEXTURE_2D, InternalTextureFormat.RGBA8,
                        64, 32, 0, PixelFormat.RGBA, null))
                .getMessage().contains("pixelType"));
    }

    @Test
    void nonPositiveAndNegativeSizesAreRefusedNamingTheField() {
        assertTrue(assertThrows(IllegalArgumentException.class,
                () -> raw("a.raw", TextureType.TEXTURE_2D, InternalTextureFormat.RGBA8,
                        0, 32, 0, PixelFormat.RGBA, PixelType.UNSIGNED_BYTE))
                .getMessage().contains("sizeX"));
        assertTrue(assertThrows(IllegalArgumentException.class,
                () -> raw("a.raw", TextureType.TEXTURE_2D, InternalTextureFormat.RGBA8,
                        -1, 32, 0, PixelFormat.RGBA, PixelType.UNSIGNED_BYTE))
                .getMessage().contains("sizeX"));
        assertTrue(assertThrows(IllegalArgumentException.class,
                () -> raw("a.raw", TextureType.TEXTURE_2D, InternalTextureFormat.RGBA8,
                        64, -1, 0, PixelFormat.RGBA, PixelType.UNSIGNED_BYTE))
                .getMessage().contains("sizeY"));
        assertTrue(assertThrows(IllegalArgumentException.class,
                () -> raw("a.raw", TextureType.TEXTURE_3D, InternalTextureFormat.RGBA8,
                        64, 32, -1, PixelFormat.RGBA, PixelType.UNSIGNED_BYTE))
                .getMessage().contains("sizeZ"));
    }

    @Test
    void parserShapesStayAcceptedUnchanged() {
        TextureDefinition.RawDefinition twoD = ordinary();
        assertEquals("textures/noise.raw", twoD.getName());
        assertEquals(TextureType.TEXTURE_2D, twoD.getTarget());
        assertEquals(64, twoD.getSizeX());
        assertEquals(32, twoD.getSizeY());
        assertEquals(0, twoD.getSizeZ());
        assertEquals(InternalTextureFormat.RGBA8, twoD.getInternalFormat());
        assertEquals(PixelFormat.RGBA, twoD.getFormat());
        assertEquals(PixelType.UNSIGNED_BYTE, twoD.getPixelType());
        // The 1D form carries sizeY/sizeZ 0/0 and the 3D form a positive sizeZ.
        assertEquals(0, raw("a.raw", TextureType.TEXTURE_1D, InternalTextureFormat.R8,
                16, 0, 0, PixelFormat.RED, PixelType.UNSIGNED_BYTE).getSizeY());
        assertEquals(8, raw("a.raw", TextureType.TEXTURE_3D, InternalTextureFormat.RGBA8,
                16, 16, 8, PixelFormat.RGBA, PixelType.UNSIGNED_BYTE).getSizeZ());
        assertEquals("textures/sky.png",
                new TextureDefinition.PNGDefinition("textures/sky.png").getName());
    }
}
