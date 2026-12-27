package org.soutalab.facet.shader.shaderpack.texture;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.model.InternalTextureFormat;
import org.soutalab.facet.shader.model.PixelFormat;
import org.soutalab.facet.shader.model.PixelType;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * A raw custom-texture entry freezes the dimensions its form carries
 * for the pack's whole life. The shaders.properties parser only ever
 * stores a positive size for every carried dimension (arity matches
 * the declared target, each size checked positive, log-and-drop
 * otherwise), and RawDefinition already refuses a non-positive sizeX
 * or negative sizeY/sizeZ. The dimension-specific entries froze any
 * size verbatim, so a zero or negative dimension only surfaced later
 * as a malformed upload shape in PackTextures. Refuse it by name
 * where it freezes; positive sizes freeze exactly as before.
 */
class CustomTextureDataRawSizeContractTest {

    private static final TextureFilteringData FILTERING = new TextureFilteringData(true, true);
    private static final byte[] CONTENT = new byte[4];

    @Test
    void rawData1dRefusesNonPositiveSizeXByName() {
        assertEquals("sizeX must be positive: 0", assertThrows(IllegalArgumentException.class,
                () -> new CustomTextureData.RawData1D(CONTENT, FILTERING,
                        InternalTextureFormat.RGBA8, PixelFormat.RGBA,
                        PixelType.UNSIGNED_BYTE, 0)).getMessage());
        assertEquals("sizeX must be positive: -3", assertThrows(IllegalArgumentException.class,
                () -> new CustomTextureData.RawData1D(CONTENT, FILTERING,
                        InternalTextureFormat.RGBA8, PixelFormat.RGBA,
                        PixelType.UNSIGNED_BYTE, -3)).getMessage());
    }

    @Test
    void rawData2dAndRectRefuseNonPositiveSizesByName() {
        assertEquals("sizeX must be positive: 0", assertThrows(IllegalArgumentException.class,
                () -> new CustomTextureData.RawData2D(CONTENT, FILTERING,
                        InternalTextureFormat.RGBA8, PixelFormat.RGBA,
                        PixelType.UNSIGNED_BYTE, 0, 2)).getMessage());
        assertEquals("sizeY must be positive: 0", assertThrows(IllegalArgumentException.class,
                () -> new CustomTextureData.RawData2D(CONTENT, FILTERING,
                        InternalTextureFormat.RGBA8, PixelFormat.RGBA,
                        PixelType.UNSIGNED_BYTE, 2, 0)).getMessage());
        assertEquals("sizeY must be positive: -1", assertThrows(IllegalArgumentException.class,
                () -> new CustomTextureData.RawDataRect(CONTENT, FILTERING,
                        InternalTextureFormat.RGBA8, PixelFormat.RGBA,
                        PixelType.UNSIGNED_BYTE, 2, -1)).getMessage());
    }

    @Test
    void rawData3dRefusesNonPositiveSizesByName() {
        assertEquals("sizeX must be positive: -2", assertThrows(IllegalArgumentException.class,
                () -> new CustomTextureData.RawData3D(CONTENT, FILTERING,
                        InternalTextureFormat.RGBA8, PixelFormat.RGBA,
                        PixelType.UNSIGNED_BYTE, -2, 2, 2)).getMessage());
        assertEquals("sizeY must be positive: 0", assertThrows(IllegalArgumentException.class,
                () -> new CustomTextureData.RawData3D(CONTENT, FILTERING,
                        InternalTextureFormat.RGBA8, PixelFormat.RGBA,
                        PixelType.UNSIGNED_BYTE, 2, 0, 2)).getMessage());
        assertEquals("sizeZ must be positive: 0", assertThrows(IllegalArgumentException.class,
                () -> new CustomTextureData.RawData3D(CONTENT, FILTERING,
                        InternalTextureFormat.RGBA8, PixelFormat.RGBA,
                        PixelType.UNSIGNED_BYTE, 2, 2, 0)).getMessage());
    }

    @Test
    void positiveSizesFreezeExactlyAsBefore() {
        assertEquals(256, new CustomTextureData.RawData1D(CONTENT, FILTERING,
                InternalTextureFormat.RGBA8, PixelFormat.RGBA,
                PixelType.UNSIGNED_BYTE, 256).getSizeX());
        CustomTextureData.RawData2D twoD = new CustomTextureData.RawData2D(CONTENT, FILTERING,
                InternalTextureFormat.RGBA8, PixelFormat.RGBA,
                PixelType.UNSIGNED_BYTE, 3, 2);
        assertEquals(3, twoD.getSizeX());
        assertEquals(2, twoD.getSizeY());
        CustomTextureData.RawData3D threeD = new CustomTextureData.RawData3D(CONTENT, FILTERING,
                InternalTextureFormat.RGBA8, PixelFormat.RGBA,
                PixelType.UNSIGNED_BYTE, 4, 4, 4);
        assertEquals(4, threeD.getSizeX());
        assertEquals(4, threeD.getSizeY());
        assertEquals(4, threeD.getSizeZ());
        assertEquals(50, new CustomTextureData.RawDataRect(CONTENT, FILTERING,
                InternalTextureFormat.RGBA8, PixelFormat.RGBA,
                PixelType.UNSIGNED_BYTE, 100, 50).getSizeY());
    }
}
