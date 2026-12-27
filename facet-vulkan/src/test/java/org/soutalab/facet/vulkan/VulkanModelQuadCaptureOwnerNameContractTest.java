package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The model-list owner name in {@code VulkanModelQuadCapture} is read from
 * bounds inside the call-site string instead of copying the owner frame out
 * with {@code substring} and copying its last two segments again. The ruling
 * is unchanged: the frame after the last {@code ModelRenderer} frame, named
 * by its last two dot segments, or the whole frame when it has fewer than
 * two dots, or {@code unknown} when there is no such frame.
 */
class VulkanModelQuadCaptureOwnerNameContractTest {

    private static String owner(String callSite) {
        return VulkanModelQuadCapture.facet$owner(callSite);
    }

    @Test
    void namesTheFrameAfterModelRendererByItsLastTwoSegments() {
        assertEquals("TileEntityEnchantmentTableRenderer.render", owner(
                "net.minecraft.client.model.ModelRenderer.render"
                        + " <- net.minecraft.client.renderer.tileentity.TileEntityEnchantmentTableRenderer.render"
                        + " <- net.minecraft.client.renderer.tileentity.TileEntityRendererDispatcher.render"));
        assertEquals("ModelBook.func_78088_a", owner(
                "a.ModelRenderer.compileDisplayList <- net.minecraft.client.model.ModelBook.func_78088_a"));
        assertEquals("Outer$Inner.run", owner(
                "a.ModelRenderer.render <- com.example.Outer$Inner.run <- b.Caller.main"));
    }

    @Test
    void fewerThanTwoDotsInTheOwnerFrameKeepsTheWholeFrame() {
        assertEquals("Renderer.render", owner("a.ModelRenderer.render <- Renderer.render <- b.Caller.main"));
        assertEquals("Renderer", owner("a.ModelRenderer.render <- Renderer <- b.Caller.main"));
        assertEquals("Renderer", owner("a.ModelRenderer.render <- Renderer"));
        assertEquals("", owner("a.ModelRenderer.render <-  <- b.Caller.main"));
        assertEquals("", owner("a.ModelRenderer.render <- "));
        assertEquals(".render", owner("a.ModelRenderer.render <- .render <- b.Caller.main"));
        assertEquals("Renderer.", owner("a.ModelRenderer.render <- x.Renderer. <- b.Caller.main"));
    }

    @Test
    void noModelRendererFrameOrNoFollowingFrameIsUnknown() {
        assertEquals("unknown", owner("unknown"));
        assertEquals("unknown", owner(""));
        assertEquals("unknown", owner("a.Renderer.render <- b.Caller.main"));
        assertEquals("unknown", owner("a.ModelRenderer.render"));
        assertEquals("unknown", owner("ModelRenderer.render <- b.Caller.main"));
    }
}
