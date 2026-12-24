package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CrashBreadcrumbsTest {
    @Test
    void newCodesDescribeWithTheirOwnFields() {
        // Item 415: the codes item 414's window needed - a first model replay, the immediate groups queued in
        // the same seconds, the raw framebuffers a mod created, and the deferred upload a later wait was
        // charged to - plus the pipeline generations the identity line also prints.
        assertEquals("pipeline-create generation=45 pipeline=0x2a renderPass=0x10",
                CrashBreadcrumbs.describe(CrashBreadcrumbs.PIPELINE_CREATE, 45L, 0x2aL, 0x10L));
        assertEquals("model-replay list=28083 texture=28082 key=0x10",
                CrashBreadcrumbs.describe(CrashBreadcrumbs.MODEL_REPLAY, 28083L, 28082L, 0x10L));
        assertEquals("immediate-group format=9 pipeline=0x2a target=0x10",
                CrashBreadcrumbs.describe(CrashBreadcrumbs.IMMEDIATE_GROUP, 9L, 0x2aL, 0x10L));
        assertEquals("raw-fbo identity=0x10 color=28072 depth=28074",
                CrashBreadcrumbs.describe(CrashBreadcrumbs.RAW_FBO, 0x10L, 28072L, 28074L));
        assertEquals("deferred-upload texture=4339 token=42 serial=7",
                CrashBreadcrumbs.describe(CrashBreadcrumbs.DEFERRED_UPLOAD, 4339L, 0x2aL, 7L));
    }

    @Test
    void item529CodesDescribeWithTheirOwnFields() {
        // Item 529: one deferred code per token-assignment site, each carrying the texture's instance serial,
        // and the batch record that says what shared a lost submission - its generation, serial, and
        // composition. R-56: the deferred codes carry the batch token and the batch record its timeline value,
        // where both used to carry the batch's fence.
        assertEquals("deferred-upload-patched-levels texture=4339 token=42 serial=7",
                CrashBreadcrumbs.describe(CrashBreadcrumbs.DEFERRED_UPLOAD_PATCHED_LEVELS, 4339L, 0x2aL, 7L));
        assertEquals("deferred-transition texture=4339 token=42 serial=7",
                CrashBreadcrumbs.describe(CrashBreadcrumbs.DEFERRED_TRANSITION, 4339L, 0x2aL, 7L));
        assertEquals("deferred-upload-level texture=4339 token=42 serial=7",
                CrashBreadcrumbs.describe(CrashBreadcrumbs.DEFERRED_UPLOAD_LEVEL, 4339L, 0x2aL, 7L));
        assertEquals("deferred-upload-image texture=4339 token=42 serial=7",
                CrashBreadcrumbs.describe(CrashBreadcrumbs.DEFERRED_UPLOAD_IMAGE, 4339L, 0x2aL, 7L));
        assertEquals("batch-submit gen=3 batch=7 timeline=42 entries=5 frame=2 deferred=3 semaphoreSets=1",
                CrashBreadcrumbs.describe(CrashBreadcrumbs.BATCH_SUBMIT, (3L << 32) | 7L, 0x2aL,
                        CrashBreadcrumbs.packBatchComposition(5, 2, 1)));
    }

    @Test
    void hsGenCodesDescribeWithTheirOwnFields() {
        // hs-gen-1: the descriptor set bound by the immediate texture pipeline names its allocation
        // generation and the texture key it was handed out for; a flush that actually ran names its
        // entrance kind, its group count and the target current at the flush.
        assertEquals("descriptor-bind set=0x2a setGen=7 textureKey=0x10",
                CrashBreadcrumbs.describe(CrashBreadcrumbs.DESCRIPTOR_BIND, 0x2aL, 7L, 0x10L));
        assertEquals("flush-entry kind=vanilla-bind groups=5 target=0x10",
                CrashBreadcrumbs.describe(CrashBreadcrumbs.FLUSH_ENTRY,
                        CrashBreadcrumbs.FLUSH_ENTRY_VANILLA_BIND, 5L, 0x10L));
        assertEquals("flush-entry kind=raw-register groups=5 target=0x10",
                CrashBreadcrumbs.describe(CrashBreadcrumbs.FLUSH_ENTRY,
                        CrashBreadcrumbs.FLUSH_ENTRY_RAW_REGISTER, 5L, 0x10L));
        assertEquals("flush-entry kind=other groups=5 target=0x10",
                CrashBreadcrumbs.describe(CrashBreadcrumbs.FLUSH_ENTRY,
                        CrashBreadcrumbs.FLUSH_ENTRY_OTHER, 5L, 0x10L));
        assertEquals("flush-entry kind=kind-99 groups=5 target=0x10",
                CrashBreadcrumbs.describe(CrashBreadcrumbs.FLUSH_ENTRY, 99L, 5L, 0x10L));
    }

    @Test
    void windowPassDescriptionCarriesTheAttachmentSignature() {
        long extent = (3440L << 32) | 1369L;
        long signature = Lane2ImmediateRecorder.facet$immediateTargetKey(37, 3, 130);
        assertEquals("window-pass colorView=0x2a depthView=0x10 extent=3440x1369"
                        + " colorFormat=37 colorCount=3 depthFormat=130",
                CrashBreadcrumbs.describe(CrashBreadcrumbs.WINDOW_PASS, 0x2aL, 0x10L, extent, signature));
    }

    /** Polls the write-through file until its content carries {@code needle} (the writer is asynchronous). */
    private static String awaitWindowPassContent(java.nio.file.Path file, String needle) throws Exception {
        String content = "";
        long deadline = System.nanoTime() + 10L * 1000L * 1000L * 1000L;
        while (System.nanoTime() < deadline) {
            if (java.nio.file.Files.isRegularFile(file)) {
                content = java.nio.file.Files.readString(file);
                if (content.contains(needle)) {
                    return content;
                }
            }
            Thread.sleep(10L);
        }
        fail("write-through file never carried " + needle + "; last content: " + content);
        return content;
    }

    @Test
    void windowPassAttachmentSignatureChangeRewritesTheLine(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir)
            throws Exception {
        java.nio.file.Path file = dir.resolve("facet-last-window-pass.log");
        CrashBreadcrumbs.resetWindowPassWriteThroughForTest();
        CrashBreadcrumbs.windowPassFileForTest = file;
        try {
            long extent = (1920L << 32) | 1080L;
            long signature = Lane2ImmediateRecorder.facet$immediateTargetKey(37, 1, 130);
            CrashBreadcrumbs.note4(CrashBreadcrumbs.WINDOW_PASS, 0xaaaaL, 0xbbbbL, extent, signature);
            String first = awaitWindowPassContent(file, "colorCount=1");
            CrashBreadcrumbs.note4(CrashBreadcrumbs.WINDOW_PASS, 0xaaaaL, 0xbbbbL, extent, signature);
            assertEquals(first, java.nio.file.Files.readString(file),
                    "an unchanged tuple inside the interval is not rewritten");
            CrashBreadcrumbs.note4(CrashBreadcrumbs.WINDOW_PASS, 0xaaaaL, 0xbbbbL, extent,
                    Lane2ImmediateRecorder.facet$immediateTargetKey(37, 2, 130));
            String changed = awaitWindowPassContent(file, "colorCount=2");
            assertTrue(changed.contains("colorCount=2"), changed);
        } finally {
            CrashBreadcrumbs.windowPassFileForTest = null;
        }
    }

    @Test
    void windowPassBurstIsCoalescedUnderTheWriteCapAndTheFinalTupleLands(
            @org.junit.jupiter.api.io.TempDir java.nio.file.Path dir) throws Exception {
        // S3 tail IO-A: dozens of tuple changes inside one interval must not become dozens of file
        // writes on any thread, and the burst's final tuple must still reach the file (trailing write),
        // because that final tuple is the one a crash would be diagnosed from.
        java.nio.file.Path file = dir.resolve("facet-last-window-pass.log");
        CrashBreadcrumbs.resetWindowPassWriteThroughForTest();
        CrashBreadcrumbs.windowPassFileForTest = file;
        try {
            long extent = (1920L << 32) | 1080L;
            long signature = Lane2ImmediateRecorder.facet$immediateTargetKey(37, 1, 130);
            for (int i = 1; i <= 64; i++) {
                CrashBreadcrumbs.note4(CrashBreadcrumbs.WINDOW_PASS, 0x1000L + i, 0xbbbbL, extent, signature);
            }
            String landed = awaitWindowPassContent(file, "colorView=0x1040");
            assertTrue(landed.contains("depthView=0xbbbb"), landed);
            long writes = CrashBreadcrumbs.windowPassWriteCountForTest();
            assertTrue(writes >= 1 && writes <= 3,
                    "64 tuple changes inside one interval must coalesce to a bounded number of writes, got "
                            + writes);
        } finally {
            CrashBreadcrumbs.windowPassFileForTest = null;
        }
    }

    @Test
    void windowPassLineCarriesTheBeginArguments() {
        long signature = Lane2ImmediateRecorder.facet$immediateTargetKey(37, 1, 130);
        assertEquals("facet last window-pass seq=7 colorView=0x2a depthView=0x10 extent=3440x1369"
                        + " colorFormat=37 colorCount=1 depthFormat=130\n",
                CrashBreadcrumbs.windowPassLine(7L, 0x2aL, 0x10L, (3440L << 32) | 1369L, signature));
    }

    @Test
    void windowPassNotesWriteThroughTheLatestTuple(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir)
            throws Exception {
        // Item 536: the ring is dumped only at a device loss, so a process-killing AV inside
        // vkCmdBeginRendering takes the fatal window's begin arguments with it. The write-through file must
        // hold the latest tuple after each change, and an unchanged tuple inside the heartbeat interval must
        // not be rewritten (the sequence number in the line would move if it were).
        java.nio.file.Path file = dir.resolve("facet-last-window-pass.log");
        CrashBreadcrumbs.resetWindowPassWriteThroughForTest();
        CrashBreadcrumbs.windowPassFileForTest = file;
        try {
            long extent = (1920L << 32) | 1080L;
            long signature = Lane2ImmediateRecorder.facet$immediateTargetKey(37, 1, 130);
            CrashBreadcrumbs.note4(CrashBreadcrumbs.WINDOW_PASS, 0xaaaaL, 0xbbbbL, extent, signature);
            String first = awaitWindowPassContent(file, "colorView=0xaaaa");
            assertTrue(first.contains("depthView=0xbbbb"), first);
            assertTrue(first.contains("extent=1920x1080"), first);
            CrashBreadcrumbs.note4(CrashBreadcrumbs.WINDOW_PASS, 0xaaaaL, 0xbbbbL, extent, signature);
            assertEquals(first, java.nio.file.Files.readString(file),
                    "an unchanged tuple inside the interval is not rewritten");
            CrashBreadcrumbs.note4(CrashBreadcrumbs.WINDOW_PASS, 0xccccL, 0xddddL, extent, signature);
            String changed = awaitWindowPassContent(file, "colorView=0xcccc");
            assertTrue(changed.contains("depthView=0xdddd"), changed);
        } finally {
            CrashBreadcrumbs.windowPassFileForTest = null;
        }
    }

    @Test
    void windowPassHeartbeatClockIsSampledNotReadPerBegin() {
        // Perf seat 51 under #1822: the unchanged-tuple heartbeat used to read nanoTime on every
        // window begin (dozens a frame, ring on by default) to test a 250 ms interval. The clock is
        // now sampled on every sixteenth note, so a heartbeat can lag at most fifteen extra begins
        // and a changed tuple still queues on its own note without waiting for a sample.
        int due = 0;
        for (long seq = 1L; seq <= 1600L; seq++) {
            if (CrashBreadcrumbs.windowPassHeartbeatClockSampleDue(seq)) {
                due++;
                assertEquals(0L, seq % 16L, "sample only on every sixteenth note, seq=" + seq);
            }
        }
        assertEquals(100, due, "1600 notes sample the heartbeat clock 100 times, not 1600");
        assertTrue(CrashBreadcrumbs.windowPassHeartbeatClockSampleDue(16L));
        assertFalse(CrashBreadcrumbs.windowPassHeartbeatClockSampleDue(15L));
        assertFalse(CrashBreadcrumbs.windowPassHeartbeatClockSampleDue(17L));
    }

    @Test
    void windowPassHeartbeatStillRewritesAnUnchangedTupleAfterTheInterval(
            @org.junit.jupiter.api.io.TempDir java.nio.file.Path dir) throws Exception {
        // The sampled clock must not lose the heartbeat: once the interval has passed, unchanged
        // notes reach a sample within sixteen begins and the line is rewritten with the newer seq.
        java.nio.file.Path file = dir.resolve("facet-last-window-pass.log");
        CrashBreadcrumbs.resetWindowPassWriteThroughForTest();
        CrashBreadcrumbs.windowPassFileForTest = file;
        try {
            long extent = (1920L << 32) | 1080L;
            long signature = Lane2ImmediateRecorder.facet$immediateTargetKey(37, 1, 130);
            CrashBreadcrumbs.note4(CrashBreadcrumbs.WINDOW_PASS, 0xaaaaL, 0xbbbbL, extent, signature);
            String first = awaitWindowPassContent(file, "seq=1 ");
            Thread.sleep(300L);
            for (int i = 0; i < 16; i++) {
                CrashBreadcrumbs.note4(CrashBreadcrumbs.WINDOW_PASS, 0xaaaaL, 0xbbbbL, extent, signature);
            }
            String heartbeat = awaitWindowPassContent(file, "seq=16 ");
            assertTrue(heartbeat.contains("colorView=0xaaaa"), heartbeat);
            assertFalse(first.equals(heartbeat), "heartbeat rewrites the line with the sampled seq");
        } finally {
            CrashBreadcrumbs.windowPassFileForTest = null;
        }
    }

    @Test
    void newCodesDoNotCollideWithTheExistingOnes() {
        int[] codes = {CrashBreadcrumbs.WINDOW, CrashBreadcrumbs.TERRAIN_PASS, CrashBreadcrumbs.CHAIN_PAIR,
                CrashBreadcrumbs.TEXTURE_UPLOAD, CrashBreadcrumbs.RAW_WRITE, CrashBreadcrumbs.PRESENT,
                CrashBreadcrumbs.COALESCED_COPY, CrashBreadcrumbs.FRAMEBUFFER_BIND, CrashBreadcrumbs.WINDOW_PASS,
                CrashBreadcrumbs.PIPELINE_CREATE, CrashBreadcrumbs.MODEL_REPLAY, CrashBreadcrumbs.IMMEDIATE_GROUP,
                CrashBreadcrumbs.RAW_FBO, CrashBreadcrumbs.DEFERRED_UPLOAD,
                CrashBreadcrumbs.DEFERRED_UPLOAD_PATCHED_LEVELS, CrashBreadcrumbs.DEFERRED_TRANSITION,
                CrashBreadcrumbs.DEFERRED_UPLOAD_LEVEL, CrashBreadcrumbs.DEFERRED_UPLOAD_IMAGE,
                CrashBreadcrumbs.BATCH_SUBMIT, CrashBreadcrumbs.DESCRIPTOR_BIND, CrashBreadcrumbs.FLUSH_ENTRY};
        java.util.Set<Integer> seen = new java.util.HashSet<Integer>();
        for (int code : codes) {
            assertTrue(seen.add(Integer.valueOf(code)), "duplicate breadcrumb code " + code);
        }
    }
}
