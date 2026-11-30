package org.soutalab.facet.glcompat.backend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * The glprobe seat-A discriminator log: the compile / first-playback pair that splits
 * "the list compile's data calls never reached the store" from "the playback VAO names
 * a different buffer id". These tests pin the log's bounds (compile lines and distinct
 * playback arrays are capped, and nothing is recorded while disarmed), the store
 * readout the compile line is built from (record presence and shadow capacity, read
 * without the lazy sync the draw gate performs), and - in source form - the two hook
 * seats: the builder right after each allocate, and the assembler at a vertex array's
 * first draw, before the readiness gate.
 */
final class GlProbeDiscriminatorLogTest {

    private static final int GL_ARRAY_BUFFER = 0x8892;
    private static final int GL_STATIC_DRAW = 0x88E4;

    @AfterEach
    void disarm() {
        GlProbeDiscriminatorLog.setEnabledForTest(false);
        GlProbeDiscriminatorLog.resetForTest();
    }

    @Test
    void disarmedLogRecordsNothing() {
        GlProbeDiscriminatorLog.resetForTest();
        GlProbeDiscriminatorLog.setEnabledForTest(false);

        GlProbeDiscriminatorLog.noteListCompile(194, false, false, -1);

        assertEquals(0, GlProbeDiscriminatorLog.compileLinesForTest(),
                "a disarmed log counts no compile lines");
        assertFalse(GlProbeDiscriminatorLog.firstPlayback(196),
                "a disarmed log claims no first playback");
        assertEquals(0, GlProbeDiscriminatorLog.playbackSeenForTest());
    }

    @Test
    void compileLinesAreBounded() {
        GlProbeDiscriminatorLog.resetForTest();
        GlProbeDiscriminatorLog.setEnabledForTest(true);

        for (int i = 0; i < GlProbeDiscriminatorLog.MAX_COMPILE_LINES + 5; i++) {
            GlProbeDiscriminatorLog.noteListCompile(100 + i, false, true, 48);
        }

        assertEquals(GlProbeDiscriminatorLog.MAX_COMPILE_LINES,
                GlProbeDiscriminatorLog.compileLinesForTest(),
                "compile lines stop at the bound, however many lists compile");
    }

    @Test
    void firstPlaybackIsClaimedOncePerVertexArrayAndBounded() {
        GlProbeDiscriminatorLog.resetForTest();
        GlProbeDiscriminatorLog.setEnabledForTest(true);

        assertTrue(GlProbeDiscriminatorLog.firstPlayback(196), "the first draw of an array is claimed");
        assertFalse(GlProbeDiscriminatorLog.firstPlayback(196), "the second draw of the same array is not");
        assertTrue(GlProbeDiscriminatorLog.firstPlayback(197), "a different array is claimed");

        for (int vao = 1000; vao < 1000 + GlProbeDiscriminatorLog.MAX_PLAYBACK_VAOS; vao++) {
            GlProbeDiscriminatorLog.firstPlayback(vao);
        }
        assertEquals(GlProbeDiscriminatorLog.MAX_PLAYBACK_VAOS,
                GlProbeDiscriminatorLog.playbackSeenForTest(),
                "distinct playback arrays stop at the bound");
        assertFalse(GlProbeDiscriminatorLog.firstPlayback(999_999),
                "past the bound, no new array is claimed");
    }

    @Test
    void defaultBoundsAreThePrePropertyBounds() {
        assertEquals(32, GlProbeDiscriminatorLog.DEFAULT_MAX_COMPILE_LINES,
                "the compile default is the bound every run before the property existed was capped by");
        assertEquals(32, GlProbeDiscriminatorLog.DEFAULT_MAX_PLAYBACK_VAOS,
                "the playback default is the bound every run before the property existed was capped by");
        assertEquals(GlProbeDiscriminatorLog.DEFAULT_MAX_COMPILE_LINES,
                GlProbeDiscriminatorLog.MAX_COMPILE_LINES,
                "with the property unset the compile bound resolves to the default");
        assertEquals(GlProbeDiscriminatorLog.DEFAULT_MAX_PLAYBACK_VAOS,
                GlProbeDiscriminatorLog.MAX_PLAYBACK_VAOS,
                "with the property unset the playback bound resolves to the default");
    }

    @Test
    void compileCapIsMarkedOnce() {
        GlProbeDiscriminatorLog.resetForTest();
        GlProbeDiscriminatorLog.setEnabledForTest(true);

        String out = captureStdout(() -> {
            for (int i = 0; i < GlProbeDiscriminatorLog.MAX_COMPILE_LINES + 3; i++) {
                GlProbeDiscriminatorLog.noteListCompile(200 + i, true, true, 64);
            }
        });

        assertEquals(GlProbeDiscriminatorLog.MAX_COMPILE_LINES,
                GlProbeDiscriminatorLog.compileLinesForTest());
        assertEquals(3, GlProbeDiscriminatorLog.compileSuppressedForTest(),
                "the compiles past the bound are counted as suppressed");
        assertTrue(GlProbeDiscriminatorLog.compileCapMarkedForTest(), "the compile cap was marked");
        assertEquals(1, occurrences(out, "FACET_GLPROBE_LIST_COMPILE_CAP limit="
                        + GlProbeDiscriminatorLog.MAX_COMPILE_LINES),
                "exactly one compile cap marker is printed: " + out);
    }

    @Test
    void playbackCapIsMarkedOnceAndOnlyForAnUnseenArray() {
        GlProbeDiscriminatorLog.resetForTest();
        GlProbeDiscriminatorLog.setEnabledForTest(true);

        String out = captureStdout(() -> {
            for (int vao = 500; vao < 500 + GlProbeDiscriminatorLog.MAX_PLAYBACK_VAOS; vao++) {
                GlProbeDiscriminatorLog.firstPlayback(vao);
            }
            GlProbeDiscriminatorLog.firstPlayback(500);
            assertFalse(GlProbeDiscriminatorLog.playbackCapMarkedForTest(),
                    "an already-claimed array past the bound suppresses nothing and marks nothing");
            GlProbeDiscriminatorLog.firstPlayback(999_998);
            GlProbeDiscriminatorLog.firstPlayback(999_999);
        });

        assertTrue(GlProbeDiscriminatorLog.playbackCapMarkedForTest(),
                "the first unseen array past the bound marks the playback cap");
        assertEquals(1, occurrences(out, "FACET_GLPROBE_LIST_PLAYBACK_CAP limit="
                        + GlProbeDiscriminatorLog.MAX_PLAYBACK_VAOS),
                "exactly one playback cap marker is printed: " + out);
    }

    @Test
    void storeReadoutReportsRecordAndShadowWithoutSyncing() {
        DirectGlExecutor executor = new DirectGlExecutor();

        assertFalse(executor.hasBufferRecord(424_242), "an unknown id has no record");
        assertEquals(-1, executor.bufferShadowCapacity(424_242),
                "an unknown id reads as no shadow");

        int buffer = executor.genBuffers();
        assertTrue(executor.hasBufferRecord(buffer), "genBuffers creates the record");
        assertEquals(-1, executor.bufferShadowCapacity(buffer),
                "a fresh record holds no shadow yet");

        ByteBuffer data = ByteBuffer.allocateDirect(48).order(ByteOrder.nativeOrder());
        executor.bindBuffer(GL_ARRAY_BUFFER, buffer);
        executor.bufferData(GL_ARRAY_BUFFER, data, GL_STATIC_DRAW);

        assertEquals(48, executor.bufferShadowCapacity(buffer),
                "after bufferData the readout reports the shadow's capacity");
    }

    @Test
    void hookSeatsAreWiredInSource() throws IOException {
        String builder = Files.readString(findRepoFile(
                "facet-vulkan/src/main/java/org/soutalab/facet/glcompat/recording/DisplayListVBOBuilder.java"));
        assertTrue(builder.contains("vbo.allocate(bigBuffer.buffer, start);")
                        && builder.contains("noteCompileForDiscriminator(vbo);"),
                "the builder notes each format VBO's compile right after its allocate");
        assertTrue(builder.contains("noteCompileForDiscriminator(quadVao.getVBO());"),
                "the line-quads VBO's compile is noted too");
        assertTrue(builder.contains("EXECUTOR.hasBufferRecord(id)")
                        && builder.contains("EXECUTOR.bufferShadowCapacity(id)")
                        && builder.contains("GLCaps.bufferStorageSupported()"),
                "the compile note reads the store state and the allocate branch at the seat");

        String assembler = Files.readString(findRepoFile(
                "facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlDrawAssembler.java"));
        assertTrue(assembler.contains("GlProbeDiscriminatorLog.firstPlayback(this.boundVertexArray)"),
                "the assembler claims a vertex array's first playback at assembly");
        int playbackSeat = assembler.indexOf("GlProbeDiscriminatorLog.firstPlayback(this.boundVertexArray)");
        int gateSeat = assembler.indexOf("ensureBufferInSink(attrib.buffer())");
        assertTrue(playbackSeat >= 0 && gateSeat > playbackSeat,
                "the playback note is read before the readiness gate syncs anything");
    }

    // -- helpers ----------------------------------------------------------------

    private static String captureStdout(Runnable body) {
        PrintStream original = System.out;
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        System.setOut(new PrintStream(buffer, true, StandardCharsets.UTF_8));
        try {
            body.run();
        } finally {
            System.setOut(original);
        }
        return buffer.toString(StandardCharsets.UTF_8);
    }

    private static int occurrences(String text, String needle) {
        int count = 0;
        int at = 0;
        while ((at = text.indexOf(needle, at)) >= 0) {
            count++;
            at += needle.length();
        }
        return count;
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
