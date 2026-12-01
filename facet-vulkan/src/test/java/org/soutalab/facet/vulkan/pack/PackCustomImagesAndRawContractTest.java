package org.soutalab.facet.vulkan.pack;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.lwjgl.vulkan.VK10.VK_FORMAT_R16G16B16A16_SFLOAT;
import static org.lwjgl.vulkan.VK10.VK_FORMAT_R5G6B5_UNORM_PACK16;
import static org.lwjgl.vulkan.VK10.VK_FORMAT_R8G8B8A8_UNORM;
import static org.lwjgl.vulkan.VK10.VK_IMAGE_TYPE_1D;
import static org.lwjgl.vulkan.VK10.VK_IMAGE_TYPE_3D;
import static org.lwjgl.vulkan.VK10.VK_IMAGE_VIEW_TYPE_1D;
import static org.lwjgl.vulkan.VK10.VK_IMAGE_VIEW_TYPE_3D;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.lwjgl.vulkan.VK13;
import org.soutalab.facet.core.shader.PackExecutionPlan;
import org.soutalab.facet.shader.model.TextureType;
import org.soutalab.facet.shader.model.InternalTextureFormat;
import org.soutalab.facet.shader.model.PixelFormat;
import org.soutalab.facet.shader.model.PixelType;
import org.soutalab.facet.shader.shaderpack.texture.CustomTextureData;
import org.soutalab.facet.shader.shaderpack.texture.TextureFilteringData;

/**
 * The custom-images-and-raw contract (Complementary audit EXE-05 / EXE-06 /
 * EXE-09): custom images keep their declared dimensionality from the
 * directive to the created image, an unaddressable ({@code none}) sampler
 * name neither crashes the plan nor collides in the executor's name map,
 * duplicate sampler claims are refused by name instead of overwriting (and
 * leaking) an image, raw pack textures upload in their own dimensions and
 * formats instead of collapsing to a 1x1 white fallback unless their client
 * arrangement is not the format's texel layout, sampler mip filtering
 * follows the filtering shape, and the atlas's PBR companions are recognised
 * names with constant default supplies.
 */
class PackCustomImagesAndRawContractTest {

    private static final TextureFilteringData FILTERING = new TextureFilteringData(false, false);

    // ------------------------------------------------------------- EXE-05

    @Test
    void customImageSpecCarriesDimensionalityAndAllowsUnaddressableNames() {
        var line = new PackExecutionPlan.CustomImageSpec("line_img", null,
                VK_FORMAT_R8G8B8A8_UNORM, 256, 1, 1, false, 0.0f, 0.0f,
                PackExecutionPlan.CustomImageSpec.Dimensionality.ONE);
        assertNull(line.samplerName(), "a 'none' sampler name is a declared, unaddressable image");
        assertEquals(PackExecutionPlan.CustomImageSpec.Dimensionality.ONE, line.dimensionality());

        assertThrows(IllegalArgumentException.class, () ->
                new PackExecutionPlan.CustomImageSpec("bad", "bad",
                        VK_FORMAT_R8G8B8A8_UNORM, 4, 1, 2, false, 0.0f, 0.0f,
                        PackExecutionPlan.CustomImageSpec.Dimensionality.ONE),
                "a 1D spec with depth 2 contradicts its dimensionality");

        var legacy = new PackExecutionPlan.CustomImageSpec("voxel", "voxel",
                VK_FORMAT_R8G8B8A8_UNORM, 8, 8, 64, false, 0.0f, 0.0f);
        assertEquals(PackExecutionPlan.CustomImageSpec.Dimensionality.THREE,
                legacy.dimensionality(), "the pre-dimensionality shape infers 3D from depth");
    }

    @Test
    void dimensionalityMapsToImageAndViewTypes() {
        assertEquals(VK_IMAGE_TYPE_1D, PackCustomImages.imageTypeFor(
                PackExecutionPlan.CustomImageSpec.Dimensionality.ONE));
        assertEquals(VK_IMAGE_VIEW_TYPE_1D, PackCustomImages.viewTypeFor(
                PackExecutionPlan.CustomImageSpec.Dimensionality.ONE));
        assertEquals(VK13.VK_IMAGE_TYPE_2D, PackCustomImages.imageTypeFor(
                PackExecutionPlan.CustomImageSpec.Dimensionality.TWO));
        assertEquals(VK_IMAGE_TYPE_3D, PackCustomImages.imageTypeFor(
                PackExecutionPlan.CustomImageSpec.Dimensionality.THREE));
        assertEquals(VK_IMAGE_VIEW_TYPE_3D, PackCustomImages.viewTypeFor(
                PackExecutionPlan.CustomImageSpec.Dimensionality.THREE));
    }

    @Test
    void duplicateSamplerClaimsAreRefusedByNameAndNullClaimsNeverCollide() {
        var first = new PackExecutionPlan.CustomImageSpec("a_img", "shared",
                VK_FORMAT_R8G8B8A8_UNORM, 4, 4, 1, false, 0.0f, 0.0f);
        var second = new PackExecutionPlan.CustomImageSpec("b_img", "shared",
                VK_FORMAT_R8G8B8A8_UNORM, 4, 4, 1, false, 0.0f, 0.0f);
        IllegalStateException refusal = assertThrows(IllegalStateException.class,
                () -> PackCustomImages.requireSamplerNamesUnique(List.of(first, second)));
        assertTrue(refusal.getMessage().contains("a_img")
                && refusal.getMessage().contains("b_img")
                && refusal.getMessage().contains("shared"),
                "the refusal names both images and the claimed sampler: " + refusal.getMessage());

        var unaddressedA = new PackExecutionPlan.CustomImageSpec("c_img", null,
                VK_FORMAT_R8G8B8A8_UNORM, 4, 1, 1, false, 0.0f, 0.0f,
                PackExecutionPlan.CustomImageSpec.Dimensionality.ONE);
        var unaddressedB = new PackExecutionPlan.CustomImageSpec("d_img", null,
                VK_FORMAT_R8G8B8A8_UNORM, 4, 1, 1, false, 0.0f, 0.0f,
                PackExecutionPlan.CustomImageSpec.Dimensionality.ONE);
        PackCustomImages.requireSamplerNamesUnique(List.of(unaddressedA, unaddressedB, first));
    }

    @Test
    void storageCapabilityReadsTheStorageFeatureBit() {
        assertTrue(PackCustomImages.storageCapable(
                org.lwjgl.vulkan.VK10.VK_FORMAT_FEATURE_STORAGE_IMAGE_BIT
                        | org.lwjgl.vulkan.VK10.VK_FORMAT_FEATURE_SAMPLED_IMAGE_BIT));
        assertFalse(PackCustomImages.storageCapable(
                org.lwjgl.vulkan.VK10.VK_FORMAT_FEATURE_SAMPLED_IMAGE_BIT));
        assertFalse(PackCustomImages.storageCapable(0));
    }

    // ------------------------------------------------------------- EXE-06

    @Test
    void rawShapesComeFromTheDataSubclass() {
        var oneD = new CustomTextureData.RawData1D(new byte[4], FILTERING,
                InternalTextureFormat.R8UI, PixelFormat.RED_INTEGER, PixelType.UNSIGNED_BYTE, 4);
        assertEquals(new PackTextures.RawShape(TextureType.TEXTURE_1D, 4, 1, 1),
                PackTextures.rawShape(oneD));
        var rect = new CustomTextureData.RawDataRect(new byte[4], FILTERING,
                InternalTextureFormat.RGBA8, PixelFormat.RGBA, PixelType.UNSIGNED_BYTE, 3, 2);
        assertEquals(new PackTextures.RawShape(TextureType.TEXTURE_RECTANGLE, 3, 2, 1),
                PackTextures.rawShape(rect));
        var threeD = new CustomTextureData.RawData3D(new byte[8], FILTERING,
                InternalTextureFormat.RGBA16F, PixelFormat.RGBA, PixelType.HALF_FLOAT, 2, 2, 2);
        assertEquals(new PackTextures.RawShape(TextureType.TEXTURE_3D, 2, 2, 2),
                PackTextures.rawShape(threeD));
    }

    @Test
    void byteExactRawArrangementsUploadUnchangedAtTheirOwnDimensions() {
        byte[] rgba = new byte[3 * 2 * 4];
        for (int i = 0; i < rgba.length; i++) {
            rgba[i] = (byte) i;
        }
        var nonSquare = new CustomTextureData.RawData2D(rgba, FILTERING,
                InternalTextureFormat.RGBA8, PixelFormat.RGBA, PixelType.UNSIGNED_BYTE, 3, 2);
        assertArrayEquals(rgba, PackTextures.rawUploadBytes(nonSquare,
                PackTextures.rawShape(nonSquare)), "a non-square RGBA8 texture uploads whole");

        byte[] line = {1, 2, 3, 4};
        var oneD = new CustomTextureData.RawData1D(line, FILTERING,
                InternalTextureFormat.R8UI, PixelFormat.RED_INTEGER, PixelType.UNSIGNED_BYTE, 4);
        assertArrayEquals(line, PackTextures.rawUploadBytes(oneD, PackTextures.rawShape(oneD)));

        byte[] volume = new byte[2 * 2 * 2 * 4 * 2];
        var threeD = new CustomTextureData.RawData3D(volume, FILTERING,
                InternalTextureFormat.RGBA16F, PixelFormat.RGBA, PixelType.HALF_FLOAT, 2, 2, 2);
        assertArrayEquals(volume, PackTextures.rawUploadBytes(threeD,
                PackTextures.rawShape(threeD)), "a 3D half-float texture uploads whole");
    }

    @Test
    void rgbRawWidensToRgbaWithTheGlFillRule() {
        byte[] rgb = {10, 20, 30, 40, 50, 60};
        var raw = new CustomTextureData.RawData2D(rgb, FILTERING,
                InternalTextureFormat.RGB8, PixelFormat.RGB, PixelType.UNSIGNED_BYTE, 2, 1);
        assertArrayEquals(new byte[]{10, 20, 30, (byte) 0xFF, 40, 50, 60, (byte) 0xFF},
                PackTextures.rawUploadBytes(raw, PackTextures.rawShape(raw)),
                "RGB gains an opaque alpha, colour bytes unchanged");

        byte[] rgbHalf = new byte[3 * 2];
        var rawHalf = new CustomTextureData.RawData2D(rgbHalf, FILTERING,
                InternalTextureFormat.RGB16F, PixelFormat.RGB, PixelType.HALF_FLOAT, 1, 1);
        assertArrayEquals(new byte[]{0, 0, 0, 0, 0, 0, 0x00, 0x3C},
                PackTextures.rawUploadBytes(rawHalf, PackTextures.rawShape(rawHalf)),
                "a half-float RGB gains alpha 1.0 in half bits (0x3C00, little-endian)");
    }

    @Test
    void inexpressibleRawArrangementsStayOnTheFallback() {
        var swapped = new CustomTextureData.RawData2D(new byte[4], FILTERING,
                InternalTextureFormat.RGBA8, PixelFormat.BGRA, PixelType.UNSIGNED_BYTE, 1, 1);
        assertNull(PackTextures.rawUploadBytes(swapped, PackTextures.rawShape(swapped)),
                "BGRA byte order is not the format's layout");

        var crossFamily = new CustomTextureData.RawData2D(new byte[4], FILTERING,
                InternalTextureFormat.RGBA8I, PixelFormat.RGBA, PixelType.BYTE, 1, 1);
        assertNull(PackTextures.rawUploadBytes(crossFamily, PackTextures.rawShape(crossFamily)),
                "an integer format declared with the non-integer pixel format is not its arrangement");

        var signedIntoUint = new CustomTextureData.RawData1D(new byte[2], FILTERING,
                InternalTextureFormat.R8UI, PixelFormat.RED_INTEGER, PixelType.BYTE, 2);
        assertNull(PackTextures.rawUploadBytes(signedIntoUint, PackTextures.rawShape(signedIntoUint)),
                "signed bytes do not read as an unsigned-integer format");

        var shortContent = new CustomTextureData.RawData2D(new byte[6], FILTERING,
                InternalTextureFormat.RGBA8, PixelFormat.RGBA, PixelType.UNSIGNED_BYTE, 2, 2);
        assertNull(PackTextures.rawUploadBytes(shortContent, PackTextures.rawShape(shortContent)),
                "content shorter than the declared shape is not an upload");
    }

    @Test
    void packedRawArrangementsNeedTheirExactPairing() {
        byte[] packed = {0x12, 0x34, 0x56, 0x78};
        var rgb565 = new CustomTextureData.RawData2D(packed, FILTERING,
                InternalTextureFormat.RGB565, PixelFormat.RGB, PixelType.UNSIGNED_SHORT_5_6_5, 2, 1);
        assertArrayEquals(packed, PackTextures.rawUploadBytes(rgb565, PackTextures.rawShape(rgb565)));

        var unpackedType = new CustomTextureData.RawData2D(new byte[12], FILTERING,
                InternalTextureFormat.RGB565, PixelFormat.RGB, PixelType.UNSIGNED_SHORT, 2, 1);
        assertNull(PackTextures.rawUploadBytes(unpackedType, PackTextures.rawShape(unpackedType)),
                "unpacked shorts are not the packed 5-6-5 layout");
    }

    @Test
    void formatLayoutAndTypeMatchingTables() {
        assertEquals(new PackTextures.FormatLayout(4, 1, 4),
                PackTextures.formatLayout(VK_FORMAT_R8G8B8A8_UNORM));
        assertEquals(new PackTextures.FormatLayout(4, 2, 8),
                PackTextures.formatLayout(VK_FORMAT_R16G16B16A16_SFLOAT));
        assertEquals(new PackTextures.FormatLayout(3, 0, 2),
                PackTextures.formatLayout(VK_FORMAT_R5G6B5_UNORM_PACK16));
        assertNull(PackTextures.formatLayout(
                org.lwjgl.vulkan.VK10.VK_FORMAT_BC1_RGBA_UNORM_BLOCK),
                "block-compressed formats are not raw-upload layouts");

        var rgba8 = PackTextures.formatLayout(VK_FORMAT_R8G8B8A8_UNORM);
        assertTrue(PackTextures.pixelTypeMatchesFormat(
                VK_FORMAT_R8G8B8A8_UNORM, PixelType.UNSIGNED_BYTE, rgba8));
        assertFalse(PackTextures.pixelTypeMatchesFormat(
                VK_FORMAT_R8G8B8A8_UNORM, PixelType.BYTE, rgba8),
                "signed bytes do not read as UNORM");
        var half = PackTextures.formatLayout(VK_FORMAT_R16G16B16A16_SFLOAT);
        assertTrue(PackTextures.pixelTypeMatchesFormat(
                VK_FORMAT_R16G16B16A16_SFLOAT, PixelType.HALF_FLOAT, half));
        assertFalse(PackTextures.pixelTypeMatchesFormat(
                VK_FORMAT_R16G16B16A16_SFLOAT, PixelType.FLOAT, half),
                "a 32-bit float does not match a 16-bit float format's width");
    }

    // ------------------------------------------------------------- EXE-09

    @Test
    void samplerMipModeFollowsTheFilteringShape() {
        assertEquals(VK13.VK_SAMPLER_MIPMAP_MODE_LINEAR,
                PackTextures.samplerMipmapMode(new TextureFilteringData(true, false)));
        assertEquals(VK13.VK_SAMPLER_MIPMAP_MODE_NEAREST,
                PackTextures.samplerMipmapMode(new TextureFilteringData(false, false)));
    }

    @Test
    void pbrCompanionNamesAreRecognised() {
        assertTrue(PackFrameEnvironment.isNormalsTextureName("normals"));
        assertTrue(PackFrameEnvironment.isSpecularTextureName("specular"));
        assertFalse(PackFrameEnvironment.isNormalsTextureName("specular"));
        assertFalse(PackFrameEnvironment.isSpecularTextureName("normals"));
        assertFalse(PackFrameEnvironment.isNormalsTextureName("gtexture"));
    }
}
