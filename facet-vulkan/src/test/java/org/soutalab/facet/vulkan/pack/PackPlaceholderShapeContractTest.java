package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.model.TextureType;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.lwjgl.vulkan.VK13.VK_FORMAT_R8G8B8A8_SINT;
import static org.lwjgl.vulkan.VK13.VK_FORMAT_R8G8B8A8_UINT;
import static org.lwjgl.vulkan.VK13.VK_FORMAT_R8G8B8A8_UNORM;
import static org.lwjgl.vulkan.VK13.VK_IMAGE_TYPE_1D;
import static org.lwjgl.vulkan.VK13.VK_IMAGE_TYPE_2D;
import static org.lwjgl.vulkan.VK13.VK_IMAGE_TYPE_3D;
import static org.lwjgl.vulkan.VK13.VK_IMAGE_VIEW_TYPE_1D;
import static org.lwjgl.vulkan.VK13.VK_IMAGE_VIEW_TYPE_3D;

/**
 * The placeholder-shape contract (shadow hunt C4-07): an unresolved binding
 * is answered by a placeholder of its own declared dimensionality and
 * component class, so a {@code uimage3D} write or an {@code isampler1D} read
 * never meets the float 2D fallback the executor started with. Arrayed and
 * cube spellings keep their base dimensionality's shape (recorded remainder).
 */
class PackPlaceholderShapeContractTest {

    @Test
    void nullAndPlainFloatSpellingsTakeTheDefaultShape() {
        PackTextures.PlaceholderShape shape = PackTextures.placeholderShape(null);
        assertEquals(TextureType.TEXTURE_2D, shape.type());
        assertEquals(VK_FORMAT_R8G8B8A8_UNORM, shape.vkFormat());

        shape = PackTextures.placeholderShape("sampler2D");
        assertEquals(TextureType.TEXTURE_2D, shape.type());
        assertEquals(VK_FORMAT_R8G8B8A8_UNORM, shape.vkFormat());
        assertEquals(VK_IMAGE_TYPE_2D, shape.imageType());
    }

    @Test
    void integerPrefixesSelectIntegerFormats() {
        assertEquals(VK_FORMAT_R8G8B8A8_UINT,
                PackTextures.placeholderShape("usampler2D").vkFormat());
        assertEquals(VK_FORMAT_R8G8B8A8_UINT,
                PackTextures.placeholderShape("uimage2D").vkFormat());
        assertEquals(VK_FORMAT_R8G8B8A8_SINT,
                PackTextures.placeholderShape("isampler3D").vkFormat());
        assertEquals(VK_FORMAT_R8G8B8A8_SINT,
                PackTextures.placeholderShape("iimage1D").vkFormat());
        // The texture spellings take the same prefix classes as sampler/image.
        assertEquals(VK_FORMAT_R8G8B8A8_UINT,
                PackTextures.placeholderShape("utexture2D").vkFormat());
        assertEquals(VK_FORMAT_R8G8B8A8_SINT,
                PackTextures.placeholderShape("itexture2D").vkFormat());
        assertEquals(VK_FORMAT_R8G8B8A8_UNORM,
                PackTextures.placeholderShape("texture2D").vkFormat());
    }

    @Test
    void dimensionalityFollowsTheSpelling() {
        PackTextures.PlaceholderShape shape = PackTextures.placeholderShape("uimage3D");
        assertEquals(TextureType.TEXTURE_3D, shape.type());
        assertEquals(VK_IMAGE_TYPE_3D, shape.imageType());
        assertEquals(VK_IMAGE_VIEW_TYPE_3D, shape.viewType());

        shape = PackTextures.placeholderShape("sampler1D");
        assertEquals(TextureType.TEXTURE_1D, shape.type());
        assertEquals(VK_IMAGE_TYPE_1D, shape.imageType());
        assertEquals(VK_IMAGE_VIEW_TYPE_1D, shape.viewType());
    }

    @Test
    void arrayedSpellingsKeepTheBaseDimensionality() {
        PackTextures.PlaceholderShape shape = PackTextures.placeholderShape("usampler2DArray");
        assertEquals(TextureType.TEXTURE_2D, shape.type());
        assertEquals(VK_FORMAT_R8G8B8A8_UINT, shape.vkFormat());
    }

    @Test
    void shadowSpellingsStayFloat() {
        PackTextures.PlaceholderShape shape = PackTextures.placeholderShape("sampler2DShadow");
        assertEquals(TextureType.TEXTURE_2D, shape.type());
        assertEquals(VK_FORMAT_R8G8B8A8_UNORM, shape.vkFormat());
    }
}
