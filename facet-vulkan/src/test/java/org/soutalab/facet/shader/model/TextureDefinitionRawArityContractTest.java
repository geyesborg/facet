package org.soutalab.facet.shader.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * The {@code shaders.properties} parser matches a raw texture's target to
 * the arity it stored (1D carries sizeY/sizeZ 0/0, 2D/RECTANGLE a positive
 * sizeY and sizeZ 0, 3D all three positive) and drops any other pairing.
 * {@link TextureDefinition.RawDefinition} checked each size alone, so
 * direct construction froze the mismatch and ShaderPack built the RawData
 * form the target names from sizes that form cannot use. The constructor
 * now refuses the desync naming the field, while every parser shape stays
 * accepted unchanged.
 */
class TextureDefinitionRawArityContractTest {

    private static TextureDefinition.RawDefinition raw(TextureType target,
            int sizeX, int sizeY, int sizeZ) {
        return new TextureDefinition.RawDefinition("textures/noise.raw", target,
                InternalTextureFormat.RGBA8, sizeX, sizeY, sizeZ,
                PixelFormat.RGBA, PixelType.UNSIGNED_BYTE);
    }

    private static void refusedNaming(String field, TextureType target,
            int sizeX, int sizeY, int sizeZ) {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> raw(target, sizeX, sizeY, sizeZ));
        assertTrue(e.getMessage().contains(field), e.getMessage());
    }

    @Test
    void oneDimensionalFormRefusesCarriedExtraDimensions() {
        refusedNaming("sizeY", TextureType.TEXTURE_1D, 16, 8, 0);
        refusedNaming("sizeZ", TextureType.TEXTURE_1D, 16, 0, 4);
    }

    @Test
    void twoDimensionalFormsRefuseMissingHeightAndCarriedDepth() {
        refusedNaming("sizeY", TextureType.TEXTURE_2D, 16, 0, 0);
        refusedNaming("sizeY", TextureType.TEXTURE_RECTANGLE, 16, 0, 0);
        refusedNaming("sizeZ", TextureType.TEXTURE_2D, 16, 8, 4);
        refusedNaming("sizeZ", TextureType.TEXTURE_RECTANGLE, 16, 8, 4);
    }

    @Test
    void threeDimensionalFormRefusesMissingDimensions() {
        refusedNaming("sizeY", TextureType.TEXTURE_3D, 16, 0, 4);
        refusedNaming("sizeZ", TextureType.TEXTURE_3D, 16, 8, 0);
    }

    @Test
    void parserShapesStayAcceptedUnchanged() {
        TextureDefinition.RawDefinition one = raw(TextureType.TEXTURE_1D, 16, 0, 0);
        assertEquals(16, one.getSizeX());
        assertEquals(0, one.getSizeY());
        assertEquals(0, one.getSizeZ());
        assertEquals(8, raw(TextureType.TEXTURE_2D, 16, 8, 0).getSizeY());
        assertEquals(8, raw(TextureType.TEXTURE_RECTANGLE, 16, 8, 0).getSizeY());
        TextureDefinition.RawDefinition three = raw(TextureType.TEXTURE_3D, 16, 8, 4);
        assertEquals(8, three.getSizeY());
        assertEquals(4, three.getSizeZ());
    }
}
