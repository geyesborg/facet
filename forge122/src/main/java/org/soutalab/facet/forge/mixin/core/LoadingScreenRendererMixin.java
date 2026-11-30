package org.soutalab.facet.forge.mixin.core;

import net.minecraft.client.LoadingScreenRenderer;
import org.soutalab.facet.harness.HarnessConfig;
import org.soutalab.facet.interfaces.LoadingProgressState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Preserve native loading task state on resize; observe its real swaps only when the fixture opts in. */
@Mixin(LoadingScreenRenderer.class)
public abstract class LoadingScreenRendererMixin implements LoadingProgressState {
    @Shadow private String currentlyDisplayedText;
    @Shadow private String message;
    @Shadow private boolean loadingSuccess;
    @Unique private int facet$captureFailures;

    @Override
    public String facet$loadingTitle() {
        return this.currentlyDisplayedText;
    }

    @Override
    public String facet$loadingMessage() {
        return this.message;
    }

    @Override
    public boolean facet$loadingSuccess() {
        return this.loadingSuccess;
    }

    @Override
    public void facet$copyLoadingTask(LoadingProgressState previous) {
        // Only task state: retain this replacement's freshly sized resolution and framebuffer.
        this.currentlyDisplayedText = previous.facet$loadingTitle();
        this.message = previous.facet$loadingMessage();
        this.loadingSuccess = previous.facet$loadingSuccess();
    }

    /** Read once: this runs on every loading-progress update. */
    private static final boolean facet$DUMP_LOADING_PROGRESS =
            HarnessConfig.bool("dumpLoadingProgress", false);

    @Inject(method = "setLoadingProgress(I)V", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/Minecraft;updateDisplay()V"), require = 0)

    private void facet$captureProgressFrame(int progress, CallbackInfo ci) {
        if (!facet$DUMP_LOADING_PROGRESS) {
            return;
        }
        try {
            Class.forName("org.soutalab.facet.validation.ValidationClient")
                    .getMethod("requestLoadingProgressDump", int.class, String.class, String.class)
                    .invoke(null, progress, this.currentlyDisplayedText, this.message);
        } catch (ReflectiveOperationException | LinkageError | RuntimeException error) {
            if (this.facet$captureFailures++ < 2) {
                System.out.println("[Facet] FACET_LOADING_PROGRESS_CAPTURE hook failed: " + error);
            }
        }
    }
}
