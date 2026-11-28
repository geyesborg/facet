package org.soutalab.celtium.vulkan;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The R-111 instrument contracts: record attempts against a non-recording command
 * buffer are counted in-process (the validation messages for the
 * {@code commandBuffer-recording} family name neither the buffer nor the frame, so
 * the VUID census could not separate never-begun from already-ended statically).
 * The seats are device-bound methods, so the shape is pinned by source contracts in
 * the house style; the counts themselves are read on the confirmation legs against
 * the log's VUID counts. The instrument is observation-only - item five pins that
 * the timestamp writes stay unconditional - and nothing here pins the D11-a slot
 * discipline's line shape, which is {@code TimestampSlotDisciplineContractTest}'s
 * contract, so this test stays green on either side of that rewrite's details.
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
    @DisplayName("R-111: the span-writer begin counts a closed attempt before its timestamp write")
    void beginCountsClosedAttempt() throws IOException {
        String body = methodBody(read(RECORDER), "int celtium$beginNamedPassTimestamp()");
        int check = body.indexOf("if (!this.frame.frameBufferOpen)");
        int count = body.indexOf("this.tsClosedBeginAttempts++;");
        int write = body.indexOf("vkCmdWriteTimestamp(this.frame.commandBuffer");
        assertTrue(check >= 0, "the begin reads the frame's recording state");
        assertTrue(count > check, "the closed attempt is counted inside the closed branch");
        assertTrue(write > count, "the count is taken at the attempt, ahead of the write");
    }

    @Test
    @DisplayName("R-111: the span-writer close counts the attempt in total and by fixed-stage name")
    void closeCountsClosedAttemptByName() throws IOException {
        String body = methodBody(read(RECORDER), "void celtium$closeNamedPassTimestamp(int slot, String name)");
        int check = body.indexOf("if (!this.frame.frameBufferOpen)");
        int count = body.indexOf("this.tsClosedCloseAttempts++;");
        int write = body.indexOf("vkCmdWriteTimestamp(this.frame.commandBuffer");
        assertTrue(check >= 0 && count > check, "the close counts the attempt inside the closed branch");
        assertTrue(write > count, "the count is taken at the attempt, ahead of the write");
        assertTrue(body.contains("\"S1_cull_lightgrid\".equals(name)")
                        && body.contains("this.tsClosedCloseCullAttempts++;"),
                "the cull span's closed closes file under their own name count");
        assertTrue(body.contains("\"S3_hiz\".equals(name)")
                        && body.contains("this.tsClosedCloseHizAttempts++;"),
                "the HiZ span's closed closes file under their own name count");
    }

    @Test
    @DisplayName("R-111: the cull and HiZ entry seats count a closed attempt ahead of the record body")
    void entrySeatsCountClosedAttempts() throws IOException {
        String adapter = read(ADAPTER);
        int guard = adapter.indexOf("this.lane1CullDispatchedFrame != this.frameCoordinator.frameId");
        assertTrue(guard >= 0, "the once-per-frame cull seat exists");
        String cullSeat = adapter.substring(guard, Math.min(adapter.length(), guard + 2600));
        int cullCount = cullSeat.indexOf("this.funnel.cullClosedAttempts++;");
        int cullCall = cullSeat.indexOf("frontend.recordCullDispatch(");
        assertTrue(cullSeat.contains("if (!this.frameCoordinator.frameBufferOpen)"),
                "the cull entry reads the coordinator's recording state");
        assertTrue(cullCount >= 0 && cullCall > cullCount,
                "the cull entry counts the attempt ahead of the record body");

        String hiz = methodBody(read(COORDINATOR), "void celtium$recordHiZBuild()");
        int hizCount = hiz.indexOf("this.funnel.hizClosedAttempts++;");
        int hizCall = hiz.indexOf("this.owner.lane1.recordHiZBuild(");
        assertTrue(hiz.contains("if (!this.frameBufferOpen)"),
                "the HiZ entry reads its own recording state");
        assertTrue(hizCount >= 0 && hizCall > hizCount,
                "the HiZ entry counts the attempt ahead of the record body");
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
        assertTrue(diagnostics.contains("\" tsClosedLast=\""),
                "VERIFY prints the last attempt's tuple");
        assertTrue(diagnostics.contains("\" tsClosedLastCmdRecording=\""),
                "VERIFY prints the second state tracker's reading at the last attempt");
    }

    @Test
    @DisplayName("R-111: the instrument observes only - the timestamp writes are not gated on the state")
    void writesStayUnconditional() throws IOException {
        String recorder = read(RECORDER);
        String begin = methodBody(recorder, "int celtium$beginNamedPassTimestamp()");
        assertFalse(begin.contains("if (this.frame.frameBufferOpen)"),
                "the begin's write is not gated on the buffer recording");
        String close = methodBody(recorder, "void celtium$closeNamedPassTimestamp(int slot, String name)");
        assertFalse(close.contains("if (this.frame.frameBufferOpen)"),
                "the close's write is not gated on the buffer recording");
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
