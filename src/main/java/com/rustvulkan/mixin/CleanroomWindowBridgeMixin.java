package com.rustvulkan.mixin;

import com.cleanroommc.client.sdl.CleanroomWindowBridge;
import com.cleanroommc.client.sdl.Window;
import com.cleanroommc.lwjgly.spi.WindowBridge;
import com.rustvulkan.RustWindowBridge;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** Installs the Rust-owned {@link WindowBridge} in place of the SDL one. The
 * SDL bridge is handed over as the fallback: until the Rust window reports up
 * it keeps every call working, and it remains installed untouched when the
 * native renderer is absent entirely. */
@Mixin(CleanroomWindowBridge.class)
public abstract class CleanroomWindowBridgeMixin {

    @Redirect(method = "install", remap = false, at = @At(value = "INVOKE", remap = false,
            target = "Lcom/cleanroommc/lwjgly/LWJGLY;setWindowBridge(Lcom/cleanroommc/lwjgly/spi/WindowBridge;)V"))
    private static void rv$swapBridge(WindowBridge installed, Window window) {
        RustWindowBridge.install(installed, window);
    }
}
