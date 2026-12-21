package org.soutalab.facet.vulkan;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;
import org.lwjgl.vulkan.VK10;
import org.soutalab.facet.core.glcompat.DirectGlVulkanSink.AttribDesc;

/**
 * The vertex-input descriptions a DirectGL pipeline is created with: the span's
 * own layout, minus the attributes the bound program's vertex shader never
 * declared. Describing an attribute the shader does not consume is what the
 * validation layer reports as WARNING-Shader-OutputNotConsumed (the E2EE census
 * run's single warning: a recorded normal at location 4 under a program whose
 * shader does not mention gl_Normal). Dropping an entry must not move the
 * offsets of the entries after it - the span's packing is the data's truth.
 */
final class DirectGlVertexInputAttributesTest {

    private static final int VEC3 = VK10.VK_FORMAT_R32G32B32_SFLOAT;
    private static final int VEC4 = VK10.VK_FORMAT_R32G32B32A32_SFLOAT;
    private static final int VEC2 = VK10.VK_FORMAT_R32G32_SFLOAT;

    /** Position, texcoord, normal - the recorded fixed-function span shape. */
    private static AttribDesc[] spanLayout() {
        return new AttribDesc[] {
                new AttribDesc(0, VEC3), new AttribDesc(2, VEC4), new AttribDesc(4, VEC3)};
    }

    @Test
    void anAttributeTheProgramNeverDeclaredIsNotDescribed() {
        AttribDesc[] declared = {new AttribDesc(0, VEC3), new AttribDesc(2, VEC4)};
        VulkanDirectGlSink.VertexInputAttribute[] described =
                VulkanDirectGlSink.vertexInputAttributes(spanLayout(), declared);
        assertEquals(2, described.length);
        assertEquals(0, described[0].location());
        assertEquals(0, described[0].offset());
        assertEquals(2, described[1].location());
        assertEquals(12, described[1].offset());
    }

    @Test
    void droppingAMiddleAttributeKeepsTheFollowingOffsets() {
        AttribDesc[] layout = {
                new AttribDesc(0, VEC3), new AttribDesc(4, VEC3), new AttribDesc(2, VEC2)};
        AttribDesc[] declared = {new AttribDesc(0, VEC3), new AttribDesc(2, VEC2)};
        VulkanDirectGlSink.VertexInputAttribute[] described =
                VulkanDirectGlSink.vertexInputAttributes(layout, declared);
        assertEquals(2, described.length);
        assertEquals(2, described[1].location());
        assertEquals(24, described[1].offset(),
                "the dropped normal's 12 bytes still precede the texcoord in the span");
    }

    @Test
    void noDeclaredListDescribesTheWholeLayout() {
        VulkanDirectGlSink.VertexInputAttribute[] described =
                VulkanDirectGlSink.vertexInputAttributes(spanLayout(), null);
        assertEquals(3, described.length);
        assertEquals(28, described[2].offset());
        VulkanDirectGlSink.VertexInputAttribute[] emptyDeclared =
                VulkanDirectGlSink.vertexInputAttributes(spanLayout(), new AttribDesc[0]);
        assertEquals(3, emptyDeclared.length);
    }

    @Test
    void aDeclaredLocationOutsideTheLayoutAddsNothing() {
        AttribDesc[] declared = {
                new AttribDesc(0, VEC3), new AttribDesc(1, VEC4),
                new AttribDesc(2, VEC4), new AttribDesc(4, VEC3)};
        VulkanDirectGlSink.VertexInputAttribute[] described =
                VulkanDirectGlSink.vertexInputAttributes(spanLayout(), declared);
        assertEquals(3, described.length);
        assertEquals(4, described[2].location());
        assertEquals(28, described[2].offset());
    }
}
