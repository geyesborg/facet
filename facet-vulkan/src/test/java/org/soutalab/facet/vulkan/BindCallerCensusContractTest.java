package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The caller signature behind the #1608 bind caller census (q-1656, {@code facet.jm.filingCensus}).
 * <p>
 * The census discriminates the established tile from its siblings by who binds each name, so the
 * signature it prints must be the production extraction itself: infrastructure frames (the census,
 * the mixin machinery, LWJGL, and the vanilla GlStateManager frame the mixin replaces) skipped,
 * the mod's own frames kept with full class names, and no line numbers, so one call site aggregates
 * to one signature across repeated binds. These tests execute the production method against
 * synthetic stacks and judge by its return value, per the contract-test rule.
 */
class BindCallerCensusContractTest {

    private static StackTraceElement frame(String className, String method) {
        return new StackTraceElement(className, method, "Synthetic.java", 1);
    }

    /** The bind's own infrastructure is skipped; the first mod frames form the signature. */
    @Test
    void signatureSkipsInfrastructureAndKeepsModFrames() {
        StackTraceElement[] stack = {
                frame("java.lang.Thread", "getStackTrace"),
                frame("org.soutalab.facet.vulkan.CaptureUploadContext", "facet$bindCallerCensus"),
                frame("org.soutalab.facet.vulkan.CaptureUploadContext", "facet$bindCensus"),
                frame("org.soutalab.facet.forge.mixin.core.GlStateManagerMixin", "facet$bindTexture"),
                frame("net.minecraft.client.renderer.GlStateManager", "func_179144_i"),
                frame("journeymap.client.render.map.MapDrawStep", "draw"),
                frame("journeymap.client.render.WorldRenderHandler", "renderStep"),
        };
        assertEquals("journeymap.client.render.map.MapDrawStep.draw"
                + " <- journeymap.client.render.WorldRenderHandler.renderStep",
                CaptureUploadContext.facet$bindCallerSignature(stack));
    }

    /** A stack of only infrastructure frames yields an empty signature, never an infrastructure name. */
    @Test
    void signatureIsEmptyWhenOnlyInfrastructureBinds() {
        StackTraceElement[] stack = {
                frame("org.spongepowered.asm.mixin.injection.callback.CallbackInfo", "cancel"),
                frame("org.lwjgl.opengl.GL11", "glBindTexture"),
                frame("net.minecraft.client.renderer.GlStateManager", "func_179144_i"),
        };
        assertEquals("", CaptureUploadContext.facet$bindCallerSignature(stack));
    }

    /** At most six caller frames are taken, so a deep stack stays one bounded signature. */
    @Test
    void signatureCapsAtSixFrames() {
        StackTraceElement[] stack = new StackTraceElement[9];
        for (int i = 0; i < stack.length; i++) {
            stack[i] = frame("journeymap.client.Frame" + i, "step");
        }
        String signature = CaptureUploadContext.facet$bindCallerSignature(stack);
        assertEquals(6, signature.split(" <- ").length);
    }
}
