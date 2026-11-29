package org.soutalab.celtium.glcompat.backend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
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
                "celtium-vulkan/src/main/java/org/soutalab/celtium/glcompat/recording/DisplayListVBOBuilder.java"));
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
                "celtium-vulkan/src/main/java/org/soutalab/celtium/glcompat/backend/DirectGlDrawAssembler.java"));
        assertTrue(assembler.contains("GlProbeDiscriminatorLog.firstPlayback(this.boundVertexArray)"),
                "the assembler claims a vertex array's first playback at assembly");
        int playbackSeat = assembler.indexOf("GlProbeDiscriminatorLog.firstPlayback(this.boundVertexArray)");
        int gateSeat = assembler.indexOf("ensureBufferInSink(attrib.buffer())");
        assertTrue(playbackSeat >= 0 && gateSeat > playbackSeat,
                "the playback note is read before the readiness gate syncs anything");
    }

    // -- helpers ----------------------------------------------------------------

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
