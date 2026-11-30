package org.soutalab.celtium.vulkan;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The R-111 contracts after the Neon window's ruling (Q12): record attempts against a
 * non-recording command buffer are stopped at guarded seats and counted in-process
 * (the validation messages for the {@code commandBuffer-recording} family name neither
 * the buffer nor the frame, so the VUID census could not separate never-begun from
 * already-ended statically). The caller seats hold the main contract - they skip span
 * and body together - and the span-writer pairs (named and pack) are the defense guard
 * behind them: a non-recording begin issues no {@code vkCmdWriteTimestamp}, consumes
 * no slot and returns -1; a non-recording close discards the pair unregistered. The
 * pack pair carries the same form under the recording-state precondition the window
 * ruled for the timestamp writers (Q5-3, filed as R-120). R-101 brings the frame
 * timestamp writers themselves (gpuMark and the frame-end pair in the coordinator)
 * under the contract: their writes sit behind the GPU pass report's collection
 * gate, so only a report-collecting leg ever exercised the gap. The state every
 * guard reads is {@code commandState.recording()}, the canonical tracker (Q12-3), and
 * the finish path's flag ordering is pinned so the tracker and the coordinator's
 * acceptance flag move together on a live frame. The seats are device-bound methods,
 * so the shapes are pinned by source contracts in the house style; the counts
 * themselves are read on the confirmation legs against the log's VUID counts. Nothing
 * here pins the D11-a slot discipline's line shape, which is
 * {@code TimestampSlotDisciplineContractTest}'s contract.
 */
class ClosedBufferRecordAttemptInstrumentTest {

    private static final String ROOT = "celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/";
    private static final String RECORDER = ROOT + "Lane2ImmediateRecorder.java";
    private static final String ADAPTER = ROOT + "VulkanBackendAdapter.java";
    private static final String COORDINATOR = ROOT + "FrameCoordinator.java";
    private static final String DIAGNOSTICS = ROOT + "BackendDiagnostics.java";

    private static String read(String repoRelative) throws IOException {
        return Files.readString(findRepoFile(repoRelative)).replace("\r\n", "\n");
    }

    /** The body of one method: from its signature to the method-closing brace line after it. */
    private static String methodBody(String source, String signature) {
        int start = source.indexOf(signature);
        assertTrue(start >= 0, "the method exists: " + signature);
        int end = source.indexOf("\n    }\n", start);
        assertTrue(end > start, "the method body closes: " + signature);
        return source.substring(start, end);
    }

    @Test
    @DisplayName("R-111: the span-writer begin counts a non-recording attempt and returns -1 before any slot or write")
    void beginCountsClosedAttempt() throws IOException {
        String body = methodBody(read(RECORDER), "int celtium$beginNamedPassTimestamp()");
        int guard = body.indexOf("if (!celtium$frameBufferRecording())");
        int count = body.indexOf("this.tsClosedBeginAttempts++;");
        int bail = body.indexOf("return -1;", guard);
        int slot = body.indexOf("int slot = this.timestampSlots++;");
        int write = body.indexOf("vkCmdWriteTimestamp(this.frame.commandBuffer");
        assertTrue(guard >= 0, "the begin reads the canonical recording state");
        assertTrue(count > guard, "the closed attempt is counted inside the guard branch");
        assertTrue(bail > count, "the guard branch returns the unusable handle");
        assertTrue(slot > bail, "no slot is consumed on the guard path (slot consumption 0)");
        assertTrue(write > slot, "the write only happens on the recording path, after the slot is taken");
    }

    @Test
    @DisplayName("R-111: the span-writer close counts a non-recording attempt in total and by fixed-stage name, and discards the pair")
    void closeCountsClosedAttemptByName() throws IOException {
        String body = methodBody(read(RECORDER), "void celtium$closeNamedPassTimestamp(int slot, String name)");
        int guard = body.indexOf("if (!celtium$frameBufferRecording())");
        int count = body.indexOf("this.tsClosedCloseAttempts++;");
        int bail = body.indexOf("return;", guard);
        int write = body.indexOf("vkCmdWriteTimestamp(this.frame.commandBuffer");
        int register = body.indexOf("this.frame.timestampPasses.put(");
        assertTrue(guard >= 0, "the close reads the canonical recording state");
        assertTrue(count > guard, "the close counts the attempt inside the guard branch");
        assertTrue(bail > count, "the guard branch returns before the write");
        assertTrue(write > bail, "the write only happens on the recording path");
        assertTrue(register > write, "the name registers only after a written close (a discarded pair stays unregistered)");
        assertTrue(body.contains("\"S1_cull_lightgrid\".equals(name)")
                        && body.contains("this.tsClosedCloseCullAttempts++;"),
                "the cull span's closed closes file under their own name count");
        assertTrue(body.contains("\"S3_hiz\".equals(name)")
                        && body.contains("this.tsClosedCloseHizAttempts++;"),
                "the HiZ span's closed closes file under their own name count");
    }

    @Test
    @DisplayName("R-111: the cull and HiZ entry seats guard on the recording state ahead of the record body")
    void entrySeatsCountClosedAttempts() throws IOException {
        String adapter = read(ADAPTER);
        int guard = adapter.indexOf("this.lane1CullDispatchedFrame != this.frameCoordinator.frameId");
        assertTrue(guard >= 0, "the once-per-frame cull seat exists");
        String cullSeat = adapter.substring(guard, Math.min(adapter.length(), guard + 2600));
        int cullCheck = cullSeat.indexOf("if (!this.frameCoordinator.commandState.recording())");
        int cullCount = cullSeat.indexOf("this.funnel.cullClosedAttempts++;");
        int cullCall = cullSeat.indexOf("frontend.recordCullDispatch(");
        assertTrue(cullCheck >= 0, "the cull entry reads the coordinator's canonical recording state");
        assertTrue(cullCount > cullCheck && cullCall > cullCount,
                "the cull entry counts the attempt inside the guard, ahead of the record body");

        String hiz = methodBody(read(COORDINATOR), "void celtium$recordHiZBuild()");
        int hizCheck = hiz.indexOf("if (!this.commandState.recording())");
        int hizCount = hiz.indexOf("this.funnel.hizClosedAttempts++;");
        int hizCall = hiz.indexOf("this.owner.lane1.recordHiZBuild(");
        assertTrue(hizCheck >= 0, "the HiZ entry reads the canonical recording state");
        assertTrue(hizCount > hizCheck && hizCall > hizCount,
                "the HiZ entry counts the attempt inside the guard, ahead of the record body");
    }

    @Test
    @DisplayName("R-101: the frame timestamp writers guard on the recording state ahead of their writes")
    void timestampWritersCountClosedAttempts() throws IOException {
        String coordinator = read(COORDINATOR);

        String mark = methodBody(coordinator, "void gpuMark(String label)");
        int markCheck = mark.indexOf("if (!this.commandState.recording())");
        int markCount = mark.indexOf("this.funnel.timestampClosedAttempts++;");
        int markNote = mark.indexOf("celtium$noteClosedRecordAttempt(\"gpuMark\")");
        int markWrite = mark.indexOf("vkCmdWriteTimestamp(");
        assertTrue(markCheck >= 0, "gpuMark reads the canonical recording state");
        assertTrue(markCount > markCheck && markNote > markCheck && markWrite > markCount,
                "gpuMark counts and files the attempt inside the guard, ahead of its write");

        String end = methodBody(coordinator, "void recordFrameEndTimestamp()");
        int endCheck = end.indexOf("if (!this.commandState.recording())");
        int endCount = end.indexOf("this.funnel.timestampClosedAttempts++;");
        int endNote = end.indexOf("celtium$noteClosedRecordAttempt(\"frameEnd\")");
        int endFlag = end.indexOf("this.frameEndTimestampWritten = true;");
        int endWrite = end.indexOf("vkCmdWriteTimestamp(");
        assertTrue(endCheck >= 0, "the frame-end writer reads the canonical recording state");
        assertTrue(endCount > endCheck && endNote > endCheck && endFlag > endCount && endWrite > endCount,
                "the frame-end writer counts and files the attempt inside the guard, ahead of the"
                        + " one-write flag and the direct write");
    }

    @Test
    @DisplayName("R-111: the counters are package-private on the funnel and every key prints on CELTIUM_VERIFY")
    void countersDeclaredAndPrinted() throws IOException {
        String recorder = read(RECORDER);
        assertTrue(recorder.contains("    long tsClosedBeginAttempts;"),
                "the begin counter is package-private for the summary");
        assertTrue(recorder.contains("    long tsClosedCloseAttempts;"),
                "the close counter is package-private for the summary");
        assertTrue(recorder.contains("    long cullClosedAttempts;"),
                "the cull entry counter is package-private for the summary");
        assertTrue(recorder.contains("    long hizClosedAttempts;"),
                "the HiZ entry counter is package-private for the summary");
        assertTrue(recorder.contains("    long timestampClosedAttempts;"),
                "the timestamp entry counter is package-private for the summary");
        String diagnostics = read(DIAGNOSTICS);
        assertTrue(diagnostics.contains("\" tsClosedAttempts=\""),
                "VERIFY prints the span-writer attempt total");
        assertTrue(diagnostics.contains("\" tsClosedBegin=\""), "VERIFY prints tsClosedBegin");
        assertTrue(diagnostics.contains("\" tsClosedClose=\""), "VERIFY prints tsClosedClose");
        assertTrue(diagnostics.contains("\" tsClosedByName=cull:\""),
                "VERIFY prints the by-name close counts");
        assertTrue(diagnostics.contains("\" cullClosedAttempts=\""),
                "VERIFY prints cullClosedAttempts");
        assertTrue(diagnostics.contains("\" hizClosedAttempts=\""),
                "VERIFY prints hizClosedAttempts");
        assertTrue(diagnostics.contains("\" timestampClosedAttempts=\""),
                "VERIFY prints timestampClosedAttempts");
        assertTrue(diagnostics.contains("\" tsClosedLast=\""),
                "VERIFY prints the last attempt's tuple");
        assertTrue(diagnostics.contains("\" tsClosedLastCmdRecording=\""),
                "VERIFY prints the second state tracker's reading at the last attempt");
    }

    @Test
    @DisplayName("R-111: the writer pair's guard reads the canonical tracker, not the acceptance flag")
    void guardReadsCanonicalState() throws IOException {
        String recorder = read(RECORDER);
        String helper = methodBody(recorder, "boolean celtium$frameBufferRecording()");
        assertTrue(helper.contains("this.frame.commandState != null && this.frame.commandState.recording()"),
                "the guard's canonical state is commandState.recording()");
    }

    @Test
    @DisplayName("R-120: the pack writer pair guards in the same form - no write, no registration, no slot advance when not recording")
    void packPairGuardForm() throws IOException {
        String recorder = read(RECORDER);
        String begin = methodBody(recorder, "int celtium$beginPackPassTimestamp()");
        int beginGuard = begin.indexOf("if (!celtium$frameBufferRecording())");
        int beginCount = begin.indexOf("this.tsClosedBeginAttempts++;");
        int beginBail = begin.indexOf("return -1;", beginGuard);
        int beginWrite = begin.indexOf("vkCmdWriteTimestamp(this.frame.commandBuffer");
        assertTrue(beginGuard >= 0, "the pack begin reads the canonical recording state");
        assertTrue(beginCount > beginGuard, "the pack begin counts the attempt inside the guard branch");
        assertTrue(beginBail > beginCount, "the pack begin's guard branch returns the unusable handle");
        assertTrue(beginWrite > beginBail, "the pack begin writes only on the recording path");

        String close = methodBody(recorder, "void celtium$closePackPassTimestamp(int slot, boolean shadowStage)");
        int closeGuard = close.indexOf("if (!celtium$frameBufferRecording())");
        int closeCount = close.indexOf("this.tsClosedCloseAttempts++;");
        int closeBail = close.indexOf("return;", closeGuard);
        int closeWrite = close.indexOf("vkCmdWriteTimestamp(this.frame.commandBuffer");
        int register = close.indexOf("this.frame.timestampPackPassNames.put(");
        int advance = close.indexOf("this.timestampSlots++;");
        assertTrue(closeGuard >= 0, "the pack close reads the canonical recording state");
        assertTrue(closeCount > closeGuard, "the pack close counts the attempt inside the guard branch");
        assertTrue(closeBail > closeCount, "the pack close's guard branch returns before the write");
        assertTrue(closeWrite > closeBail, "the pack close writes only on the recording path");
        assertTrue(register > closeWrite, "the pack name registers only after a written close");
        assertTrue(advance > register, "the slot count advances only on the recording path (a discarded pair consumes no slot)");
    }

    @Test
    @DisplayName("R-111: the finish path clears the acceptance flag where the recording ends, not at its head")
    void finishClearsTheFlagWhereTheRecordingEnds() throws IOException {
        String body = methodBody(read(COORDINATOR), "void celtium$finishFrameBuffer()");
        int stall = body.indexOf("if (this.gpuStalled)");
        assertTrue(stall >= 0, "the stalled early return exists");
        String stallBranch = body.substring(stall, body.indexOf("return;", stall));
        int reset = stallBranch.indexOf("this.commandState.reset();");
        int stallClear = stallBranch.indexOf("this.frameBufferOpen = (false);");
        assertTrue(reset >= 0 && stallClear > reset,
                "the stalled path pairs the flag clear with the state reset, reset first");
        int firstClear = body.indexOf("this.frameBufferOpen = (false);");
        assertTrue(firstClear > stall,
                "no flag clear stands at the method head: the first clear is the stalled path's own");
        int hiz = body.indexOf("this.celtium$recordHiZBuild();");
        int end = body.indexOf("this.commandState.end();");
        int liveClear = body.indexOf("this.frameBufferOpen = (false);", hiz);
        assertTrue(hiz >= 0 && end > hiz && liveClear > end,
                "the live path clears the flag after the recording ends, as submitCommands does:"
                        + " the HiZ build records while the flag is open");
    }

    /** Test working directories differ between the module gate and a repo-root run; both shapes are tried. */
    private static Path findRepoFile(String repoRelative) {
        Path direct = Paths.get(repoRelative);
        if (Files.exists(direct)) {
            return direct;
        }
        Path fromModule = Paths.get("..").resolve(repoRelative);
        if (Files.exists(fromModule)) {
            return fromModule;
        }
        throw new IllegalStateException("cannot locate " + repoRelative + " from " + Paths.get("").toAbsolutePath());
    }
}
