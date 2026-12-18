package org.soutalab.facet.glcompat.backend;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The #1822 next81 contract for the repack's per-attribute buffer/shadow
 * resolution. {@code repack} used to look each attribute's buffer record up
 * in the resource store's map and call {@code shadow.duplicate()} inside
 * its vertex loop - once per vertex x attribute - even though the record
 * and the shadow cannot change while a repack call runs: the loop's reads
 * are absolute ({@code shadow.get(index)}), no write path runs during
 * assembly, and assembly is single-threaded with no re-entry into repack.
 * {@code prepareRepackBuffers} now resolves each non-generic attribute
 * once per repack call into the assembler's scratch pair, and both
 * consumers (the divisor broadcast scan and the vertex loop) read the
 * scratch.
 * <p>
 * The execution tests drive the production preparation directly against a
 * real runtime's resource store. One assertion set is a source pin, and
 * says so per AGENTS.md: that repack prepares before its consumers and
 * that the vertex loop reads the scratch are wiring shapes no device-free
 * execution can observe (the repack entry point needs a live sink), so
 * the shape itself is the contract there.
 */
class RepackBufferScratchContractTest {

    private static final int GL_FLOAT = 0x1406;

    private static DirectGlDrawAssembler.ResolvedAttrib attrib(int index, int buffer, boolean generic) {
        return new DirectGlDrawAssembler.ResolvedAttrib(index, buffer, 3, GL_FLOAT, false,
                false, 0, 0L, generic, 0);
    }

    private static DirectGlRecords.Buffer bufferWith(byte... bytes) {
        DirectGlRecords.Buffer buffer = new DirectGlRecords.Buffer();
        buffer.shadow = ByteBuffer.wrap(bytes);
        return buffer;
    }

    @Test
    void prepareResolvesRecordAndOneDuplicatePerAttribute() {
        DirectGlRuntime runtime = new DirectGlRuntime();
        DirectGlDrawAssembler assembler = new DirectGlDrawAssembler(runtime);
        DirectGlRecords.Buffer buffer = bufferWith((byte) 1, (byte) 2, (byte) 3);
        runtime.resourceStore.buffers.put(7, buffer);

        assembler.prepareRepackBuffers(List.of(attrib(0, 7, false)));

        assertSame(buffer, assembler.repackBufferAt(0));
        ByteBuffer shadow = assembler.repackShadowAt(0);
        assertNotSame(buffer.shadow, shadow, "the scratch holds a duplicate, not the live shadow");
        assertEquals(buffer.shadow.capacity(), shadow.capacity());
        assertEquals(2, shadow.get(1), "the duplicate reads the shadow's bytes by absolute index");
        shadow.position(2);
        assertEquals(0, buffer.shadow.position(),
                "moving the duplicate's position never moves the live shadow's");
    }

    @Test
    void genericAndMissingAttributesResolveToNull() {
        DirectGlRuntime runtime = new DirectGlRuntime();
        DirectGlDrawAssembler assembler = new DirectGlDrawAssembler(runtime);
        runtime.resourceStore.buffers.put(7, bufferWith((byte) 1));

        assembler.prepareRepackBuffers(List.of(attrib(0, 7, true), attrib(1, 99, false)));

        assertNull(assembler.repackBufferAt(0), "generic attributes are skipped by both consumers");
        assertNull(assembler.repackShadowAt(0));
        assertNull(assembler.repackBufferAt(1), "a missing record stays missing, as the map lookup left it");
        assertNull(assembler.repackShadowAt(1));
    }

    @Test
    void reprepareReplacesStaleEntries() {
        DirectGlRuntime runtime = new DirectGlRuntime();
        DirectGlDrawAssembler assembler = new DirectGlDrawAssembler(runtime);
        DirectGlRecords.Buffer first = bufferWith((byte) 1);
        DirectGlRecords.Buffer second = bufferWith((byte) 9, (byte) 8);
        runtime.resourceStore.buffers.put(7, first);
        assembler.prepareRepackBuffers(List.of(attrib(0, 7, false)));
        ByteBuffer firstShadow = assembler.repackShadowAt(0);

        runtime.resourceStore.buffers.put(7, second);
        assembler.prepareRepackBuffers(List.of(attrib(0, 7, false)));

        assertSame(second, assembler.repackBufferAt(0));
        assertNotSame(firstShadow, assembler.repackShadowAt(0),
                "each repack call re-resolves, so a replaced record never serves a stale duplicate");
        assertEquals(8, assembler.repackShadowAt(0).get(1));
    }

    @Test
    void repackWiringReadsTheScratch() throws IOException {
        Path source = Path.of("facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/"
                + "DirectGlDrawAssembler.java");
        if (!Files.exists(source)) {
            source = Path.of("src/main/java/org/soutalab/facet/glcompat/backend/DirectGlDrawAssembler.java");
        }
        String text = Files.readString(source);
        int repack = text.indexOf("private VertexBindingSpan repack(");
        int prepare = text.indexOf("prepareRepackBuffers(attribs);", repack);
        int broadcast = text.indexOf("long[] broadcastSrc = null;", repack);
        assertTrue(prepare > repack && prepare < broadcast,
                "repack prepares the scratch before the broadcast scan reads it");
        assertTrue(text.contains("ByteBuffer shadow = this.repackShadowScratch[a];"),
                "the vertex loop reads the prepared duplicate instead of duplicating per vertex");
    }
}
