package com.rustvulkan.mixin;

import java.util.concurrent.Future;
import java.util.concurrent.locks.LockSupport;

import net.minecraft.server.integrated.IntegratedServer;

import com.rustvulkan.RustVulkanMod;

import com.google.common.util.concurrent.Futures;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** Vanilla parks the client on {@code Futures.getUnchecked} until the server
 * thread runs the posted shutdown task. When a second shutdown path already
 * ran (a LAN player disconnect or kick racing this quit — MC-92255), the
 * server thread exits without draining the queue and the client waits
 * forever. Bail as soon as the server can no longer run the task: the queued
 * work is a best-effort flush, not state the client needs to proceed. */
@Mixin(IntegratedServer.class)
public abstract class IntegratedServerMixin {

    @Redirect(method = "initiateShutdown", at = @At(value = "INVOKE",
            target = "Lcom/google/common/util/concurrent/Futures;getUnchecked(Ljava/util/concurrent/Future;)Ljava/lang/Object;"))
    private <V> V rv$boundedShutdownWait(Future<V> future) {
        while (!future.isDone() && ((IntegratedServer) (Object) this).isServerRunning() && serverThreadAlive()) {
            LockSupport.parkNanos(2_000_000L);
        }
        if (!future.isDone()) {
            RustVulkanMod.LOGGER.warn("Integrated server exited without running the queued shutdown task; continuing world unload");
            return null;
        }
        return Futures.getUnchecked(future);
    }

    private static boolean serverThreadAlive() {
        for (Thread t : Thread.getAllStackTraces().keySet()) {
            if ("Server thread".equals(t.getName())) {
                return t.isAlive();
            }
        }
        return false;
    }
}
