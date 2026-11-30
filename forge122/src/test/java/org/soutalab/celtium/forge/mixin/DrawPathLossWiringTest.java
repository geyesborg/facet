package org.soutalab.celtium.forge.mixin;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The L-F drawpath dispositions (DP-01/02/03/27/28/29/30), pinned at the source seams the offline
 * suite can check, in the shape {@code CeltiumFunnelSummaryPrintSiteTest} established: the behaviour
 * that needs a running game (the counters moving in a leg, the stall-injection positive control) is
 * covered by the confirmation legs; what must not silently regress is the wiring - an unconditional
 * count at each seat, and the censuses' presence in the verification summary.
 */
class DrawPathLossWiringTest {

    private static String read(String repoRelative, String moduleRelative) throws Exception {
        return Files.readString(findRepoFile(repoRelative, moduleRelative)).replace("\r\n", "\n");
    }

    private static Path findRepoFile(String repoRelative, String moduleRelative) {
        Path direct = Paths.get(repoRelative);
        if (Files.exists(direct)) {
            return direct;
        }
        Path fromModule = Paths.get(moduleRelative);
        if (Files.exists(fromModule)) {
            return fromModule;
        }
        Path up = Paths.get("..").resolve(repoRelative);
        if (Files.exists(up)) {
            return up;
        }
        return direct;
    }

    /** DP-01: all three pre-backend deaths are noted, and the swallowed count is outside its print gate. */
    @Test
    void offerFunnelDeathsAreCountedUnconditionally() throws Exception {
        String mixin = read(
                "forge122/src/main/java/org/soutalab/celtium/forge/mixin/core/WorldVertexBufferUploaderMixin.java",
                "src/main/java/org/soutalab/celtium/forge/mixin/core/WorldVertexBufferUploaderMixin.java");
        assertTrue(mixin.contains("OfferFunnelCensus.noteNoData()"), "the no-buffer return is counted");
        assertTrue(mixin.contains("OfferFunnelCensus.noteNoAddress()"), "the address==0 return is counted");
        int catchAt = mixin.indexOf("catch (Throwable error)");
        int noteAt = mixin.indexOf("OfferFunnelCensus.noteSwallowed()", catchAt);
        int gateAt = mixin.indexOf("if (celtium$swallowed < 3)", catchAt);
        assertTrue(catchAt >= 0 && noteAt > catchAt, "the broad catch notes the swallowed offer");
        assertTrue(gateAt > noteAt,
                "the count is taken before (outside) the print budget gate, so it never stops at three");
    }

    /** DP-01/03/29: the three censuses are aggregated into the verification summary. */
    @Test
    void censusesReachTheVerificationSummary() throws Exception {
        String diagnostics = read(
                "celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/BackendDiagnostics.java",
                "../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/BackendDiagnostics.java");
        assertTrue(diagnostics.contains("celtium/offerDeaths["), "offer funnel deaths are in VERIFY");
        assertTrue(diagnostics.contains("celtium/nativeDrawSkips["), "native draw skips are in VERIFY");
        assertTrue(diagnostics.contains("celtium/noCameraSkips["), "no-camera skips are in VERIFY");
    }

    /** DP-02/DP-03: a refused native draw is a counted skip; only the no-backend invariant still throws. */
    @Test
    void nativeDrawRefusalSkipsInsteadOfThrowing() throws Exception {
        String draw = read(
                "forge122/src/main/java/org/soutalab/celtium/core/CeltiumNativeDraw.java",
                "src/main/java/org/soutalab/celtium/core/CeltiumNativeDraw.java");
        assertTrue(draw.contains("NativeDrawSkipCensus.noteStalledSkip()"), "the stall skip is counted");
        assertTrue(draw.contains("NativeDrawSkipCensus.noteRefusedSkip()"), "the refusal skip is counted");
        assertFalse(draw.contains("native VertexBuffer draw refused"),
                "the refusal no longer throws into uncaught callers");
        assertTrue(draw.contains("native VertexBuffer draw without an active Vulkan backend"),
                "the no-backend invariant still throws");
    }

    /**
     * DP-02's exit (Fix B): a shutter refusal with a frame open is handed back uncancelled, so the
     * vanilla body's glDrawArrays becomes the Lane 3 excursion; every other refusal stays a counted
     * skip, and the mixin's cancel is conditional on the entry having handled the draw.
     */
    @Test
    void nativeDrawShutterRefusalExitsToTheExcursion() throws Exception {
        String draw = read(
                "forge122/src/main/java/org/soutalab/celtium/core/CeltiumNativeDraw.java",
                "src/main/java/org/soutalab/celtium/core/CeltiumNativeDraw.java");
        assertTrue(draw.contains("backend.lastRefusalWasCustomProgram()"),
                "the excursion branch keys on the typed refusal kind, not the reason text");
        assertTrue(draw.contains("DirectGlFrameBridge.bound()"),
                "the excursion requires an open frame recording to borrow");
        assertTrue(draw.contains("NativeDrawSkipCensus.noteExcursion()"),
                "the excursion is counted apart from the skips");
        int excursionAt = draw.indexOf("NativeDrawSkipCensus.noteExcursion()");
        int skipAt = draw.indexOf("NativeDrawSkipCensus.noteRefusedSkip()", excursionAt);
        assertTrue(skipAt > excursionAt,
                "the counted skip remains the fate of every refusal the excursion does not take");
        String recorder = read(
                "celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java",
                "../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java");
        assertTrue(recorder.contains("this.lastRefusalCustomProgram = true;"),
                "the shutter records the typed kind beside the reason text");
        assertTrue(recorder.contains("this.lastRefusalCustomProgram = false;"),
                "the kind is reset at every offer's entry, with the reason text");
        String mixin = read(
                "forge122/src/main/java/org/soutalab/celtium/forge/mixin/core/VertexBufferMixin.java",
                "src/main/java/org/soutalab/celtium/forge/mixin/core/VertexBufferMixin.java");
        int callAt = mixin.indexOf("if (CeltiumNativeDraw.vertexBuffer(this.celtium$geometry, mode))");
        int cancelAt = mixin.indexOf("callback.cancel();", callAt);
        assertTrue(callAt >= 0 && cancelAt > callAt,
                "the mixin cancels only when the entry handled the draw; an excursion refusal "
                        + "leaves the vanilla body to run");
    }

    /**
     * Audit #37 A中-1 (ruling #19233): the shutter's scope is the buffer's provenance, captured
     * at the mixin's construction seat - the recorder refuses a program-bound retained offer
     * only for a mod's own buffer, and the retained entry's excursion repeats the same term, so
     * a vanilla draw is neither converted nor skipped for a guest program's refusal, and the
     * Q5 counted skip remains the fate of the program owner's buffer only.
     */
    @Test
    void shutterScopeIsTheBuffersProvenance() throws Exception {
        String recorder = read(
                "celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java",
                "../celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/Lane2ImmediateRecorder.java");
        assertTrue(recorder.contains(
                "if (boundProgram != 0 && (retained == null || retained.provenance() == DrawProvenance.MOD)) {"),
                "the shutter refuses a retained offer only when the buffer is the program owner's own");
        String draw = read(
                "forge122/src/main/java/org/soutalab/celtium/core/CeltiumNativeDraw.java",
                "src/main/java/org/soutalab/celtium/core/CeltiumNativeDraw.java");
        assertTrue(draw.contains("geometry.provenance() == DrawProvenance.MOD"),
                "the excursion branch repeats the provenance term at the exit itself");
        String mixin = read(
                "forge122/src/main/java/org/soutalab/celtium/forge/mixin/core/VertexBufferMixin.java",
                "src/main/java/org/soutalab/celtium/forge/mixin/core/VertexBufferMixin.java");
        assertTrue(mixin.contains("new NativeGeometryBuffer(DrawProvenance.capture())"),
                "provenance is captured at the construction seat, while the creator is on the stack");
    }

    /**
     * Lux Fix B §3-1 (bridge half): the cancelled vanilla bind/unbind would have carried the
     * array binding into the converter's state mirrors, so the mixin forwards it - the native
     * id at bind, zero at unbind and after the upload - and the excursion draw's pointers then
     * name the buffer whose bytes the gate adopts from the native residence.
     */
    @Test
    void vertexBufferBindReachesTheConverterBindingMirrors() throws Exception {
        String mixin = read(
                "forge122/src/main/java/org/soutalab/celtium/forge/mixin/core/VertexBufferMixin.java",
                "src/main/java/org/soutalab/celtium/forge/mixin/core/VertexBufferMixin.java");
        int bindAt = mixin.indexOf("this.celtium$geometry.bind();");
        int forwardAt = mixin.indexOf(
                "GLSMBuffers.glBindBuffer(OpenGlHelper.GL_ARRAY_BUFFER, this.celtium$geometry.id())", bindAt);
        assertTrue(bindAt >= 0 && forwardAt > bindAt,
                "the native bind is mirrored into the converter's binding state with the same id");
        int unbindMethodAt = mixin.indexOf("private void celtium$unbind");
        int unbindAt = mixin.indexOf("NativeGeometryBuffer.unbind();", unbindMethodAt);
        int forwardZeroAt = mixin.indexOf(
                "GLSMBuffers.glBindBuffer(OpenGlHelper.GL_ARRAY_BUFFER, 0)", unbindAt);
        assertTrue(unbindMethodAt >= 0 && unbindAt > unbindMethodAt && forwardZeroAt > unbindAt,
                "the native unbind clears the converter's binding mirror too");
    }

    /** DP-27: the loading progress stop at three failures names itself. */
    @Test
    void loadingProgressStopIsNamed() throws Exception {
        String progress = read(
                "forge122/src/main/java/org/soutalab/celtium/core/CeltiumLoadingProgress.java",
                "src/main/java/org/soutalab/celtium/core/CeltiumLoadingProgress.java");
        assertTrue(progress.contains("native loading progress disabled after"),
                "the three-failure stop prints a line naming the stop");
    }

    /** DP-28: the item-mesh probe covers all seven lists, and the old two-list stamp shape is gone. */
    @Test
    void itemMeshProbeCoversAllSevenLists() throws Exception {
        String mixin = read(
                "forge122/src/main/java/org/soutalab/celtium/forge/mixin/core/RenderItemMixin.java",
                "src/main/java/org/soutalab/celtium/forge/mixin/core/RenderItemMixin.java");
        assertTrue(mixin.contains("celtium$captureProbe(model, probeFirst, probeLast, probeCounts)"),
                "the build records stamps for every list");
        assertTrue(mixin.contains("plan.probeCounts[i]") && mixin.contains("plan.probeLast[i]"),
                "the hit path re-verifies size and last-quad identity per list");
        assertFalse(mixin.contains("faceProbeQuad"),
                "the null+UP-only probe shape (DP-28's hole) does not come back");
    }

    /** DP-29: each no-camera guard notes its skip in the shared census. */
    @Test
    void noCameraGuardsAreCounted() throws Exception {
        String flag = read(
                "forge122/src/main/java/org/soutalab/celtium/forge/mixin/core/MinecraftSkipWorldWithoutCameraMixin.java",
                "src/main/java/org/soutalab/celtium/forge/mixin/core/MinecraftSkipWorldWithoutCameraMixin.java");
        assertTrue(flag.contains("NoCameraSkipCensus.noteFlagTrue()"), "flag-true frames are counted");
        String world = read(
                "forge122/src/main/java/org/soutalab/celtium/forge/mixin/core/EntityRendererSkipWorldWithoutCameraMixin.java",
                "src/main/java/org/soutalab/celtium/forge/mixin/core/EntityRendererSkipWorldWithoutCameraMixin.java");
        assertTrue(world.contains("NoCameraSkipCensus.noteWorldSkip()"), "world skips are counted");
        assertTrue(world.contains("NoCameraSkipCensus.noteWorldRendered()"),
                "a rendered frame closes the consecutive run");
        String hud = read(
                "forge122/src/main/java/org/soutalab/celtium/forge/mixin/core/GuiIngameForgeNoPlayerGuardMixin.java",
                "src/main/java/org/soutalab/celtium/forge/mixin/core/GuiIngameForgeNoPlayerGuardMixin.java");
        assertTrue(hud.contains("NoCameraSkipCensus.noteHudSkip()"), "HUD skips are counted");
    }
}
