package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract tests for Mod Wave 2 (#1878 async worker/offscreen FBO safety) and
 * Mod Wave 3 (#1877 FullFrameRenderThread slot/clear/HUD-composite races + foreign-target flush weight).
 */
class ModCompatWave2AndWave3ContractTest {

    private static String readRepoFile(String relativePath) throws IOException {
        Path direct = Path.of(relativePath);
        if (Files.isRegularFile(direct)) {
            return Files.readString(direct, StandardCharsets.UTF_8);
        }
        Path parent = Path.of("..").resolve(relativePath);
        if (Files.isRegularFile(parent)) {
            return Files.readString(parent, StandardCharsets.UTF_8);
        }
        throw new IOException("Could not locate " + relativePath);
    }

    private static String methodWindow(String src, String signature, int length) {
        int idx = src.indexOf(signature);
        assertTrue(idx >= 0, "Missing signature: " + signature);
        return src.substring(idx, Math.min(src.length(), idx + length));
    }

    @Test
    void frameCoordinatorPinsWorkerSlotConfirmsBeforeProducerAndOpensHudComposite() throws IOException {
        String fc = readRepoFile("facet-vulkan/src/main/java/org/soutalab/facet/vulkan/FrameCoordinator.java");

        assertTrue(fc.contains("private int workerExpectedSlot = -1;"),
                "FrameCoordinator must track workerExpectedSlot to prevent slot divergence (#1877)");
        assertTrue(fc.contains("this.frameSlot = this.workerExpectedSlot >= 0 ? this.workerExpectedSlot : this.nextFrameSlot;"),
                "beginFrame must pin frameSlot to workerExpectedSlot when executing a deferred packet (#1877)");
        assertTrue(fc.contains("this.nextFrameSlot = (this.frameSlot + 1) % FRAME_SLOTS;"),
                "beginFrame must advance nextFrameSlot relative to the chosen frameSlot (#1877)");

        String deferBegin = methodWindow(fc, "void beginDeferredFrameIfEligible()", 2600);
        assertTrue(deferBegin.contains("facet$noteSlotConfirmed(slot, false);"),
                "beginDeferredFrameIfEligible must confirm completed slot before producer takes FrameLinearRing holds (#1877)");

        String execBody = methodWindow(fc, "void executeDeferredPacket(", 6500);
        assertTrue(execBody.contains("this.workerExpectedSlot = packet.slot;"),
                "executeDeferredPacket must install workerExpectedSlot from packet.slot");
        assertTrue(execBody.contains("this.workerExpectedSlot = -1;"),
                "executeDeferredPacket must clear workerExpectedSlot in finally");
        assertTrue(execBody.contains("facet$pollCompletedSlots();"),
                "executeDeferredPacket must proactively poll completed slots after packet execution");

        int hudCase = execBody.indexOf("case FullFrameRenderThread.OP_HUD_COMPOSITE ->");
        assertTrue(hudCase >= 0, "Missing OP_HUD_COMPOSITE case");
        String hudWindow = execBody.substring(hudCase, Math.min(execBody.length(), hudCase + 400));
        assertTrue(hudWindow.contains("this.funnel.facet$ensureFrameRecording();"),
                "OP_HUD_COMPOSITE must ensure frame recording is open instead of silently dropping (#1877)");
    }

    @Test
    void gllessFrameTargetScopesReplayGlsmClearOverrideToReplayThread() throws IOException {
        String gft = readRepoFile("facet-vulkan/src/main/java/org/soutalab/facet/vulkan/GllessFrameTarget.java");

        assertTrue(gft.contains("private volatile Thread replayGlsmClearThread;"),
                "GllessFrameTarget must thread-scope replayGlsmClearOverride (#1877)");
        assertFalse(gft.contains("hasReplayGlsmClearOverride"),
                "Unscoped boolean hasReplayGlsmClearOverride must not remain (#1877)");

        String mainClearWaiting = methodWindow(gft, "boolean mainClearWaiting()", 600);
        assertTrue(mainClearWaiting.contains("Thread.currentThread() == this.replayGlsmClearThread"),
                "mainClearWaiting must only observe replayGlsmClearOverride on the replay thread");

        String applyClears = methodWindow(gft, "private void applyGameClears(VkCommandBuffer command)", 900);
        assertTrue(applyClears.contains("Thread.currentThread() == this.replayGlsmClearThread"),
                "applyGameClears must only consume replayGlsmClearOverride on the replay thread");
    }

    @Test
    void lane2RecorderWave2AndWave3GuardsAreInPlace() throws IOException {
        String l2 = readRepoFile("facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java");

        // Wave 2: async worker drain before Client-thread texture uploads & gameClear async guard
        assertTrue(l2.contains("private void facet$awaitFullFrameWorkerIdleIfActive(String reason)"),
                "Lane2ImmediateRecorder must provide facet$awaitFullFrameWorkerIdleIfActive");
        String announcer = readRepoFile("facet-vulkan/src/main/java/org/soutalab/facet/vulkan/TextureMirrorAnnouncer.java");
        assertTrue(announcer.contains("facet$awaitFullFrameWorkerIdleIfActive(\"announce-dynamic-texture\")"));
        assertTrue(l2.contains("facet$awaitFullFrameWorkerIdleIfActive(\"establish-atlas\")"));
        assertTrue(l2.contains("facet$awaitFullFrameWorkerIdleIfActive(\"raw-write-direct\")"));
        assertTrue(l2.contains("facet$awaitFullFrameWorkerIdleIfActive(\"supply-lightmap\")"));
        assertTrue(l2.contains("facet$awaitFullFrameWorkerIdleIfActive(\"supply-mirror\")"));

        String gameClear = methodWindow(l2, "public void facet$gameClear(int mask, int drawFbo)", 9000);
        assertTrue(gameClear.contains("boolean deferForAsyncFrame = this.frame.deferredFrameActive && this.frame.activeDeferredPacket != null;"),
                "facet$gameClear must guard direct offscreen chain-pair clear against active deferred frame");

        // Wave 3 (#1877): HUD composite defers VK_IMAGE_LAYOUT_UNDEFINED check to worker during deferred frame
        String hudFront = methodWindow(l2, "private void facet$compositeHudCacheFront(", 1800);
        int deferredCheck = hudFront.indexOf("if (this.frame.deferredFrameActive && this.frame.activeDeferredPacket != null)");
        int undefinedCheck = hudFront.indexOf("hudTarget.faceLayout(frontFace) == VK_IMAGE_LAYOUT_UNDEFINED");
        assertTrue(deferredCheck > 0 && undefinedCheck > deferredCheck,
                "facet$compositeHudCacheFront must enqueue OP_HUD_COMPOSITE before checking faceLayout == VK_IMAGE_LAYOUT_UNDEFINED (#1877)");

        String hudReplay = methodWindow(l2, "void facet$replayDeferredHudComposite(FullFrameRenderThread.Op op)", 500);
        assertTrue(hudReplay.contains("op.hudTarget.faceLayout(op.hudFrontFace) == VK_IMAGE_LAYOUT_UNDEFINED"),
                "facet$replayDeferredHudComposite must check faceLayout == VK_IMAGE_LAYOUT_UNDEFINED on the worker (#1877)");

        // Wave 3 (mod weight): foreign-target flushPendingBeforeGlDraw short-circuit
        String flushGlDraw = methodWindow(l2, "this.flushBeforeGlDrawWithGroups++;", 6500);
        int dropPack = flushGlDraw.indexOf("facet$dropPackWindowMainGroups();");
        int shortCircuit = flushGlDraw.indexOf("&& !queuedForCurrent", dropPack);
        int deferredCapture = flushGlDraw.indexOf("if (this.frame.deferredFrameActive && this.frame.activeDeferredPacket != null)", dropPack);
        assertTrue(dropPack > 0 && shortCircuit > dropPack && shortCircuit < deferredCapture,
                "flushPendingBeforeGlDraw must short-circuit empty current-target flushes before deferred bailout and flushImmediateWindow");
    }
}
