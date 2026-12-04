package com.rustvulkan.mixin;

import net.minecraft.crash.CrashReport;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The vanilla crash path queries GL while filling report sections; with no
 * context current on the client thread (splash owns it during init) LWJGL
 * hard-aborts the JVM before the report is ever written. Dumping the throwable
 * to stderr here keeps the real exception visible on the console. */
@Mixin(CrashReport.class)
public abstract class CrashReportMixin {

    @Inject(method = "<init>", at = @At("HEAD"))
    private static void rv$logCause(String description, Throwable reportThrowable, CallbackInfo ci) {
        System.err.println("[rustvulkan] crash report: " + description);
        if (reportThrowable != null) {
            reportThrowable.printStackTrace();
        }
    }
}
