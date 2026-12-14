package org.soutalab.facet.forge.mixin.core;

import java.nio.FloatBuffer;

import javax.vecmath.Matrix4f;

import net.minecraft.client.gui.GuiScreen;
import net.minecraftforge.client.ForgeHooksClient;

import org.soutalab.facet.vulkan.FacetBackend;
import org.soutalab.facet.vulkan.FacetBackends;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * The owner of the item camera transform in the mirror.
 * <p>
 * Forge applies an item's {@code ItemCameraTransforms} with a raw GL call that bypasses {@code GlStateManager}:
 * {@code handleCameraTransforms} calls this method (Forge 1.12.2-14.23.5.2847, {@code ForgeHooksClient.java:425-440}),
 * whose body is {@code GL11.glMultMatrix(matrixBuf)} (ibid.:444-455). Every other matrix call in the game goes through
 * {@code GlStateManager}, which {@code GlStateManagerMixin} already mirrors - this one had no owner, so a GUI item, a
 * held sword and a dropped item all lost their own transform (measured: the JEI slot grid filled edge to edge with a
 * flat texture, and the dropped item large and dark because its GROUND translate/rotate/scale 0.5 never arrived).
 * <p>
 * This is the public entry every transform type passes through - {@code GUI}, {@code FIRST_PERSON},
 * {@code THIRD_PERSON} and {@code GROUND} - so hooking it here covers all of them with one owner and no per-item
 * special case. The stub's raw {@code glMultMatrixf} stays a census on purpose: {@code Project.gluPerspective} reaches
 * that same raw call <em>after</em> {@link GluProjectionMixin} has mirrored the frustum into the projection stack, and
 * applying both would reflect one operation twice. One operation, one owner.
 */
@Mixin(ForgeHooksClient.class)
public class ForgeHooksClientMixin {
    /** Reused per call: this runs for every item drawn, and the matrix is 16 floats. */
    private static final float[] facet$matrix = new float[16];
    private static final float[] facet$column = new float[4];

    @Inject(method = "multiplyCurrentGlMatrix", at = @At("HEAD"), require = 0)
    private static void facet$multiplyCurrentGlMatrix(Matrix4f matrix, CallbackInfo info) {
        FacetBackend backend = FacetBackends.current();
        if (backend == null) {
            return;
        }
        try {
            // The same column-major order Forge itself copies into the FloatBuffer, so the mirror's multiply sees
            // exactly the matrix GL would have received.
            for (int i = 0; i < 4; i++) {
                matrix.getColumn(i, facet$column);
                System.arraycopy(facet$column, 0, facet$matrix, i * 4, 4);
            }
            backend.multiplyMatrix(FloatBuffer.wrap(facet$matrix));
        } catch (Throwable ignored) {
            // The backend records its own diagnostics; nothing here may break vanilla rendering.
        }
    }

    /**
     * Outer {@code screen} bracket around {@code ForgeHooksClient.drawScreen} (issue #1723).
     * <p>
     * {@code GuiScreenDrawMixin} only hooks {@code GuiScreen.drawScreen}, and
     * {@code GuiContainerDrawMixin} only covers {@code GuiContainer}. Every other screen subclass
     * that overrides {@code drawScreen} - notably {@code GuiMainMenu}, which draws its translucent
     * background gradients and opaque {@code MINECRAFT} / {@code JAVA EDITION} logos before calling
     * {@code super.drawScreen} - previously executed those pre-super draws outside the
     * {@code screen} bracket ({@code FramePassTimings.uiSectionActive() == false}). Without
     * {@code closedInUiBracket}, the batcher treated the opaque logos as order-free and sorted them
     * ahead of the translucent gradients, blending the two screen gradients on top of the logos.
     * <p>
     * Bracketing {@code ForgeHooksClient.drawScreen} (the single Forge entry point invoked by
     * {@code EntityRenderer.updateCameraAndRender}) keeps {@code screen} open across
     * {@code DrawScreenEvent.Pre}, the full {@code drawScreen} override, and
     * {@code DrawScreenEvent.Post}. Both {@code FramePassTimings} and {@code FrameBudgetTimings}
     * track bracket nesting by depth, so the inner {@code GuiScreen}/{@code GuiContainer} brackets
     * compose cleanly. {@code remap = false} prevents Mixin from remapping Forge's {@code drawScreen}
     * to {@code GuiScreen}'s SRG name.
     */
    @Inject(method = "drawScreen", at = @At("HEAD"), remap = false, require = 0)
    private static void facet$drawScreenBegin(GuiScreen screen, int mouseX, int mouseY,
                                              float partialTicks, CallbackInfo info) {
        org.soutalab.facet.vulkan.FrameCoordinator.ensureFrameRecordingAny();
        org.soutalab.facet.vulkan.FramePassTimings.begin("screen");
        org.soutalab.facet.vulkan.FrameBudgetTimings.renderStageBracketBegin(
                org.soutalab.facet.vulkan.FrameBudgetTimings.RENDER_BRACKET_SCREEN);
    }

    @Inject(method = "drawScreen", at = @At("RETURN"), remap = false, require = 0)
    private static void facet$drawScreenEnd(GuiScreen screen, int mouseX, int mouseY,
                                            float partialTicks, CallbackInfo info) {
        org.soutalab.facet.vulkan.FrameBudgetTimings.renderStageBracketEnd(
                org.soutalab.facet.vulkan.FrameBudgetTimings.RENDER_BRACKET_SCREEN);
        org.soutalab.facet.vulkan.FramePassTimings.end("screen");
    }
}
