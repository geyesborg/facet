package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The lifetime half of the DrawIndexed family fix
 * (PACK-DRAWINDEXED-FAMILY-DIAGNOSIS-2026-11-30): a draw the pack capture window
 * held must still name live buffers when the settle emits it. Both killers of a
 * held buffer - the assembler's stream replacement retiring the previous stream
 * buffer, and a guest deleting its own buffer mid-hold - funnel through the
 * sink's one destroy seat, and {@code VulkanHostBuffer.delete()} zeroes the
 * handle field synchronously, so an unguarded settle bound handle zero
 * (VUID 04001/09493/04008/07312; a device loss on RADV).
 * <p>
 * The pin's sequence is pinned behaviourally here (the value carries no Vulkan
 * state); the sink wiring around it - pin at the hold, consult at the destroy,
 * release at the settle, and the emit's dead-handle safety net with its census
 * count - lives inside device-bound methods, so it is pinned by source
 * contracts in the shape {@code DrawpathLxBundleContractTest} established.
 */
class HeldDrawBufferLifetimeTest {

    private static final String SINK =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanDirectGlSink.java";
    private static final String ASSEMBLER =
            "facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlDrawAssembler.java";

    @Test
    void unpinnedDestroyRunsImmediately() {
        VulkanDirectGlSink.HoldPin pin = new VulkanDirectGlSink.HoldPin();
        assertTrue(pin.destroyRequested(), "no pins outstanding: the destroy runs now");
        assertFalse(pin.destroyDeferred());
    }

    @Test
    void pinnedDestroyDefersToTheReleaseAndDischargesOnce() {
        VulkanDirectGlSink.HoldPin pin = new VulkanDirectGlSink.HoldPin();
        pin.pin();
        assertFalse(pin.destroyRequested(), "a pin is outstanding: the destroy defers");
        assertTrue(pin.destroyDeferred());
        assertTrue(pin.release(), "the last release discharges the deferred destroy");
        assertFalse(pin.destroyDeferred(), "the discharge is spent");
        assertFalse(pin.release(), "a further release discharges nothing");
        assertTrue(pin.destroyRequested(), "unpinned again: a new destroy runs now");
    }

    @Test
    void aBufferPinnedTwiceNeedsBothReleases() {
        // One pin per reference: a buffer serving as both the vertex and the index
        // source of a held draw is pinned twice and released twice.
        VulkanDirectGlSink.HoldPin pin = new VulkanDirectGlSink.HoldPin();
        pin.pin();
        pin.pin();
        assertFalse(pin.destroyRequested());
        assertFalse(pin.release(), "one reference still holds the buffer");
        assertTrue(pin.destroyDeferred(), "the destroy is still deferred");
        assertTrue(pin.release(), "the second release discharges it");
        assertEquals(0, pin.pins());
    }

    @Test
    void releaseWithoutAPinIsANoOp() {
        VulkanDirectGlSink.HoldPin pin = new VulkanDirectGlSink.HoldPin();
        assertFalse(pin.release(), "nothing pinned, nothing deferred: nothing to discharge");
        assertEquals(0, pin.pins(), "the count never goes negative");
    }

    @Test
    void theSinkWiringPinsConsultsAndReleases() throws IOException {
        String sink = read(SINK);
        assertTrue(sink.contains("heldVertexBuffer.hold.pin()"),
                "the hold takes a pin on the vertex buffer");
        assertTrue(sink.contains("heldIndexBuffer.hold.pin()"),
                "the hold takes a pin on the index buffer");
        assertTrue(sink.contains("rec.hold.destroyRequested()"),
                "the destroy seat consults the pin before deleting");
        assertTrue(sink.contains("releaseHeldBuffer(heldVertexBuffer)"),
                "the settle callbacks release the vertex pin");
        assertTrue(sink.contains("releaseHeldBuffer(heldIndexBuffer)"),
                "the settle callbacks release the index pin");
    }

    @Test
    void theEmitHasTheDeadHandleSafetyNet() throws IOException {
        String sink = read(SINK);
        assertTrue(sink.contains("DirectGlRefusalCensus.noteHeldDeadBufferDrop("),
                "a held draw whose buffer is dead at settle is a counted drop, not a null bind");
        assertTrue(sink.contains("vertexSink=") && sink.contains("indexSink="),
                "the census line names the spans' sink ids");
        assertTrue(sink.contains("originOf(vertexBuffer)") && sink.contains("originOf(indexBuffer)"),
                "the census line names each buffer's provenance (stream vs guest)");
    }

    @Test
    void streamBuffersCarryTheirProvenance() throws IOException {
        String sink = read(SINK);
        assertTrue(sink.contains("public long createStreamBuffer(long sizeBytes, int usageFlags)"),
                "the sink records stream provenance at creation");
        String assembler = read(ASSEMBLER);
        assertTrue(assembler.contains("bufferOps().createStreamBuffer("),
                "the assembler's stream buffers are created through the stream seat");
    }

    @Test
    void theCensusSummaryCarriesTheDropCount() {
        String summary = org.soutalab.facet.glcompat.backend.DirectGlRefusalCensus.refusalSummary();
        assertTrue(summary.contains(" heldDeadBufferDrops="),
                "the verify line carries the held-dead-buffer drop count: " + summary);
    }

    private static String read(String repoRelative) throws IOException {
        return Files.readString(findRepoFile(repoRelative));
    }

    private static Path findRepoFile(String repoRelative) {
        Path direct = Paths.get(repoRelative);
        if (Files.exists(direct)) {
            return direct;
        }
        Path fromModule = Paths.get("..").resolve(repoRelative);
        if (Files.exists(fromModule)) {
            return fromModule;
        }
        throw new IllegalStateException("cannot locate " + repoRelative + " from "
                + Paths.get("").toAbsolutePath());
    }
}
