package org.soutalab.celtium.forge.ui;

import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.I18n;
import net.minecraft.util.text.TextComponentString;
import org.soutalab.celtium.core.frame.FrameContext;
import org.soutalab.celtium.forge.ShaderFrameStateFeeder;
import org.soutalab.celtium.vulkan.pack.PackActivationMachine;
import org.soutalab.celtium.vulkan.pack.PackFrameEnvironment;
import org.soutalab.celtium.vulkan.pack.ShaderPackRuntime;

import java.nio.file.Path;

/**
 * The forge side's single seat for the shader pack runtime: owns the runtime instance (rooted
 * at {@code <gameDir>/shaderpacks}), the {@link CeltiumConfig} the selection persists in, and
 * the native frame seat the frame owner opens while its frame command buffer is recording.
 *
 * <p>Frame flow (Sol ruling, SOL-LANE2WINDOWS-RULING-2026-11-29): the frame-drive mixin
 * calls {@link #onWorldPassBegin(float)} at the head of every world pass - it syncs the
 * selection from the config, feeds the pack's frame state and, when the native frame seat
 * is open (the frame coordinator's integration point), opens the Lane 2 capture through
 * the runtime. The mixin's RETURN injection calls {@link #onWorldPassEnd()}, which builds
 * the environment, records the pack frame with the capture feeding its windows, settles
 * the capture on the outcome and closes the pack window. With no seat open the head hook
 * is state feeding only, so it is safe in every configuration.
 */
public final class ShaderPackAccess {

    private static ShaderPackRuntime runtime;
    private static CeltiumConfig config;
    private static String syncedSelection;

    private ShaderPackAccess() {
    }

    public static synchronized CeltiumConfig config() {
        if (config == null) {
            try {
                config = org.soutalab.celtium.FacetMod.options();
            } catch (IllegalStateException notYetAvailable) {
                config = CeltiumConfig.load();
            }
        }
        return config;
    }

    public static synchronized ShaderPackRuntime runtime() {
        if (runtime == null) {
            Path gameDir = Minecraft.getMinecraft().gameDir.toPath();
            runtime = new ShaderPackRuntime(gameDir.resolve("shaderpacks"));
            runtime.addTransitionListener((packName, from, to, reason, failures, frame) -> {
                if (to == PackActivationMachine.State.FAILED) {
                    notifyPackFailed(packName, reason);
                }
            });
        }
        return runtime;
    }

    /**
     * The ruling Q-A section 7 notification: when a pack's failure budget is spent
     * and it terminates into FAILED, the user hears about it exactly once, in the
     * in-game chat. The machine fires the FAILED transition only on entry and
     * FAILED is terminal until the user re-selects the pack, so a second
     * notification always means a new activation failed again. The persisted
     * selection is never erased by a failure (section 7 (iii)).
     */
    private static void notifyPackFailed(String packName, String reason) {
        Minecraft mc = Minecraft.getMinecraft();
        if (mc == null || mc.ingameGUI == null) {
            return;
        }
        mc.ingameGUI.getChatGUI().printChatMessage(new TextComponentString(
                I18n.format("celtium.chat.packFailed",
                        packName == null ? "" : packName, reason)));
    }

    /**
     * Selects a pack (or disables packs for an empty name): persists the choice in the config
     * and activates it in the runtime. Called by the shader pack screen.
     *
     * @return true when the resulting state matches the request
     */
    public static synchronized boolean selectPack(String packName) {
        CeltiumConfig cfg = config();
        cfg.shaders.shaderPack = packName == null ? "" : packName;
        cfg.save();
        // An explicit selection on the screen - even of the pack already selected -
        // invalidates the synced marker and forces a re-sync (ruling Q-A): this is
        // one of the only three releases of a FAILED / COMPILE_FAILED pack, and the
        // automatic per-frame sync must never perform it.
        syncedSelection = null;
        return syncSelection();
    }

    /** Applies the runtime's pending option values: recompiles the pack and persists them. */
    public static synchronized boolean applyPendingOptions() {
        ShaderPackRuntime rt = runtime();
        boolean applied = rt.applyPendingOptions();
        if (applied) {
            CeltiumConfig cfg = config();
            cfg.shaders.shaderPackOptionOverrides.clear();
            cfg.shaders.shaderPackOptionOverrides.putAll(rt.pendingOptionValues());
            cfg.save();
        }
        return applied;
    }

    /** Brings the runtime's activation in line with the persisted selection. */
    public static synchronized boolean syncSelection() {
        CeltiumConfig cfg = config();
        String wanted = cfg.shaders.shaderPack == null ? "" : cfg.shaders.shaderPack;
        if (wanted.equals(syncedSelection)) {
            return runtime().packActive() == !wanted.isEmpty();
        }
        syncedSelection = wanted;
        ShaderPackRuntime rt = runtime();
        if (wanted.isEmpty()) {
            rt.deactivate();
            return true;
        }
        rt.pendingOptionValues().clear();
        rt.pendingOptionValues().putAll(cfg.shaders.shaderPackOptionOverrides);
        return rt.activate(wanted);
    }

    /** The partial ticks of the pass whose head ran last (the return takes none). */
    private static float passPartialTicks;

    /**
     * The world pass' head (Sol ruling, SOL-LANE2WINDOWS-RULING-2026-11-29): the
     * selection sync, the frame-state feeding from the live world - the camera
     * matrices are sampled here, right after this pass' camera setup - and the
     * opening of the Lane 2 capture. The head opens the native command buffer
     * when needed; pack draws wait for RETURN while the world draws into the capture.
     */
    public static void onWorldPassBegin(float partialTicks) {
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.world == null || mc.getRenderViewEntity() == null) {
            return;
        }
        ShaderPackRuntime rt;
        synchronized (ShaderPackAccess.class) {
            syncSelection();
            rt = runtime();
            if (!rt.packActive()) {
                return;
            }
        }
        passPartialTicks = partialTicks;
        // Feed the pack's frame state from the live world, seat or no seat.
        ShaderFrameStateFeeder.fill(mc, rt.compiledPack().frameState(), partialTicks);
        // The native frame seat lives on ShaderPackRuntime (the forge module cannot name
        // LWJGL types); the frame owner opens it there for the duration of one frame.
        if (!ShaderPackRuntime.nativeFrameOpen()
                && org.soutalab.celtium.vulkan.CeltiumBackends.current()
                        instanceof org.soutalab.celtium.vulkan.VulkanBackendAdapter backend) {
            backend.celtium$beginPackFrame();
        }
        rt.beginSeatedCapture();
    }

    /**
     * The world pass' return: the pack frame is recorded now, with the capture the
     * head opened feeding its Lane 2 windows; the capture settles on the recording's
     * outcome and the frame promotes only on success (Q-B ruling,
     * OPUS-PACK-RUNTIME-RULING-2026-11-29). Then the pack window closes, so the
     * window spans exactly the world pass. The seat itself stays open - the frame
     * owner closes it at the frame's end, which is also the window's backstop close.
     */
    public static void onWorldPassEnd() {
        try {
            Minecraft mc = Minecraft.getMinecraft();
            ShaderPackRuntime rt;
            synchronized (ShaderPackAccess.class) {
                rt = runtime();
            }
            if (mc.world != null && mc.getRenderViewEntity() != null && rt.packActive()
                    && ShaderPackRuntime.nativeFrameOpen()) {
                org.soutalab.celtium.vulkan.pack.Lane2CaptureSession session =
                        ShaderPackRuntime.seatCaptureSession();
                PackFrameEnvironment.Lane2Windows lane2 = session != null
                        ? new org.soutalab.celtium.vulkan.pack.PackLane2Windows(session)
                        : PackFrameEnvironment.Lane2Windows.NONE;
                PackFrameEnvironment env = ShaderFrameStateFeeder.buildEnvironment(
                        mc, rt.compiledPack().frameState(), passPartialTicks,
                        ShaderPackRuntime.seatSwapchainTargets(), lane2);
                FrameContext ctx = new FrameContext(ShaderPackRuntime.seatFrameId(),
                        mc.world.getWorldTime() > Integer.MAX_VALUE ? Integer.MAX_VALUE
                                : (int) mc.world.getWorldTime(),
                        passPartialTicks);
                rt.finishSeatedCapture(ctx, env);
            } else if (ShaderPackRuntime.seatCaptureSession() != null) {
                // The pass cannot record (no world, no seat): the capture still
                // settles - as failed - so its held work replays through the fixed
                // path instead of stranding.
                rt.finishSeatedCapture(null, null);
            }
        } finally {
            ShaderPackRuntime.endPackWindow();
        }
    }
}
