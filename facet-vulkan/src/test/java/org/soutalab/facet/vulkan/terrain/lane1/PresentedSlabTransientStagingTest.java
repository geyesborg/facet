package org.soutalab.facet.vulkan.terrain.lane1;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.geometry.GeneralQuad;
import org.soutalab.facet.core.geometry.PackedAxisQuad;
import org.soutalab.facet.vulkan.SectionQuadCensus;

import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Presented-slab census re-reads must not call {@link SlabSpace#segment} on a transient
 * device-local space: after an upload flush there is no CPU copy, so segment() would allocate
 * a fresh uninitialized staging chunk (garbage read) and file it without a flush (leak),
 * once per watched section and capture. The device-free fake below mirrors that staging shape;
 * the source pins keep the production override and the store's read seat on the contract.
 */
class PresentedSlabTransientStagingTest {

    private static final String SPACE =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/DeviceLocalSlabSpace.java";
    private static final String STORE =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/TerrainSectionStore.java";

    private static String readSource(String repoRelative) throws IOException {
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

    private static String slice(String text, String startMarker, String endMarker) {
        int start = text.indexOf(startMarker);
        int end = text.indexOf(endMarker, start + startMarker.length());
        assertTrue(start >= 0, "start marker not found: " + startMarker);
        assertTrue(end > start, "end marker not found after start: " + endMarker);
        return text.substring(start, end);
    }

    private static PackedAxisQuad axisQuad(int texture, int cellU, int cellV) {
        return PackedAxisQuad.of(0, 0, 0, 1, false, 1, 1, texture, cellU, cellV,
                15, 15, 255, 0, 0, 0, 0);
    }

    private static GeneralQuad general(int textureIndex) {
        return new GeneralQuad(new float[12], textureIndex, 0, 0, 0);
    }

    /** A 16-entry rect table: index 5 sits on cell (11,6), index 9 on cell (26,25). */
    private static float[] rectTable() {
        float[] rects = new float[16 * 4];
        rects[5 * 4] = 11.0f / 64.0f;
        rects[5 * 4 + 1] = 6.0f / 32.0f;
        rects[9 * 4] = 26.0f / 64.0f;
        rects[9 * 4 + 1] = 25.0f / 32.0f;
        return rects;
    }

    /**
     * Device-free stand-in for the transient device-local space: segment() hands out a fresh
     * 0x5A-prefilled chunk per call and files it until flushRange drops it. It leaves
     * readSegment() at the interface default (refuse), so the fail-safe default contract is
     * exercised too, and the counters make any read-path allocation or leak observable.
     */
    private static final class TransientSlabSpace implements SlabSpace {
        private final long capacity;
        private final Map<Long, MemorySegment> pending = new HashMap<>();
        private int allocations;
        private int flushes;

        TransientSlabSpace(long capacity) {
            this.capacity = capacity;
        }

        @Override
        public long capacity() {
            return capacity;
        }

        @Override
        public MemorySegment segment(long offset, long length) {
            checkRange(offset, length);
            allocations++;
            MemorySegment chunk = Arena.ofAuto().allocate(length, 16L);
            chunk.fill((byte) 0x5A);
            pending.put(offset, chunk);
            return chunk;
        }

        @Override
        public void flushRange(long offset, long length) {
            flushes++;
            pending.remove(offset);
        }

        @Override
        public long bufferHandle() {
            return 0L;
        }

        @Override
        public long bufferBaseOffset() {
            return 0L;
        }

        int allocations() {
            return allocations;
        }

        int flushes() {
            return flushes;
        }

        int pendingCount() {
            return pending.size();
        }

        private void checkRange(long offset, long length) {
            if (offset < 0L || length < 0L || offset + length > capacity) {
                throw new IndexOutOfBoundsException("range [" + offset + ", +" + length
                        + ") is outside the test slab space of " + capacity + " bytes");
            }
        }
    }

    @Test
    void transientSpaceRefusesPresentedReReadsWithoutStagingOrLeaking() {
        SectionQuadCensus.setWatchedForTest("14,3,12");
        TransientSlabSpace axis = new TransientSlabSpace(1 << 20);
        TransientSlabSpace general = new TransientSlabSpace(1 << 20);
        TransientSlabSpace aux = new TransientSlabSpace(1 << 16);
        TerrainSectionStore store = new TerrainSectionStore(axis, general, aux);
        try {
            SectionGeometry geometry = new SectionGeometry(
                    List.of(axisQuad(56, 11, 6), axisQuad(57, 2, 9)),
                    List.of(), List.of(),
                    List.of(general(5), general(9)),
                    List.of(), List.of(), new short[0]);
            store.upload(14, 3, 12, geometry, 1L);

            assertTrue(axis.allocations() > 0, "upload stages axis bytes");
            assertTrue(general.allocations() > 0, "upload stages general bytes");
            assertEquals(0, axis.pendingCount(), "upload leaves no unflushed staging");
            assertEquals(0, general.pendingCount(), "upload leaves no unflushed staging");
            int axisAllocations = axis.allocations();
            int axisFlushes = axis.flushes();
            int generalAllocations = general.allocations();
            int generalFlushes = general.flushes();

            assertFalse(store.capturePresentedSlab(14, 3, 12),
                    "a transient space cannot provide stored bytes for the presented re-read");
            assertEquals(axisAllocations, axis.allocations(),
                    "presented axis re-read must not allocate fresh staging");
            assertEquals(axisFlushes, axis.flushes(),
                    "presented axis re-read must not flush or drop a new chunk");
            assertEquals(0, axis.pendingCount(),
                    "presented axis re-read must not file staging without a flush");
            String axisSummary = SectionQuadCensus.summary();
            assertTrue(axisSummary.contains("presented=[absent]"), axisSummary);
            assertFalse(axisSummary.contains("presented=[quads="), axisSummary);

            assertFalse(store.capturePresentedGeneralSlab(14, 3, 12, rectTable(), 64.0f, 32.0f),
                    "a transient space cannot provide stored bytes for the presented general re-read");
            assertEquals(generalAllocations, general.allocations(),
                    "presented general re-read must not allocate fresh staging");
            assertEquals(generalFlushes, general.flushes(),
                    "presented general re-read must not flush or drop a new chunk");
            assertEquals(0, general.pendingCount(),
                    "presented general re-read must not file staging without a flush");
            String generalSummary = SectionQuadCensus.summary();
            assertTrue(generalSummary.contains("presentedGeneral=[absent]"), generalSummary);
            assertFalse(generalSummary.contains("presentedGeneral=[quads="), generalSummary);
        } finally {
            SectionQuadCensus.clearSection(14, 3, 12);
            SectionQuadCensus.resetWatchedForTest();
        }
    }

    @Test
    void hostBackedPresentedReReadsStillReadStoredBytes() {
        SectionQuadCensus.setWatchedForTest("14,3,12");
        TerrainSectionStore store = new TerrainSectionStore(new HostSlabSpace(1 << 20),
                new HostSlabSpace(1 << 20), new HostSlabSpace(1 << 16));
        try {
            SectionGeometry geometry = new SectionGeometry(
                    List.of(axisQuad(56, 11, 6)), List.of(), List.of(),
                    List.of(general(5)), List.of(), List.of(), new short[0]);
            store.upload(14, 3, 12, geometry, 1L);

            assertTrue(store.capturePresentedSlab(14, 3, 12));
            assertTrue(store.capturePresentedGeneralSlab(14, 3, 12, rectTable(), 64.0f, 32.0f));
            String summary = SectionQuadCensus.summary();
            assertTrue(summary.contains("presented=[quads=1 distinct=1 match=true"), summary);
            assertTrue(summary.contains("presentedGeneral=[quads=1 distinct=1"), summary);
            assertTrue(summary.contains("tex=56/cell=(11,6):1"), summary);
            assertTrue(summary.contains("tex=5/cell=(11,6):1"), summary);
            assertFalse(summary.contains("presented=[absent]"), summary);
            assertFalse(summary.contains("presentedGeneral=[absent]"), summary);
        } finally {
            SectionQuadCensus.clearSection(14, 3, 12);
            SectionQuadCensus.resetWatchedForTest();
        }
    }

    @Test
    void deviceLocalTransientSpaceRefusesReadBackWithoutTouchingStaging() throws IOException {
        String space = readSource(SPACE);
        int signature = space.indexOf("public MemorySegment readSegment(long offset, long length)");
        assertTrue(signature >= 0, "DeviceLocalSlabSpace must override readSegment");
        int bodyStart = space.indexOf('{', signature);
        int bodyEnd = space.indexOf("public void flushRange(long offset, long length)", bodyStart);
        assertTrue(bodyStart > signature && bodyEnd > bodyStart, "readSegment body located");
        String body = space.substring(bodyStart, bodyEnd);
        assertTrue(body.contains("offset + length > capacity"), body);
        assertTrue(body.contains("if (transientStaging)"), body);
        assertTrue(body.contains("return null;"), body);
        assertFalse(body.contains("stagingSegments"), body);
        assertFalse(body.contains("stagingAddresses"), body);
        assertFalse(body.contains("nmemAlignedAlloc"), body);
        assertFalse(body.contains("segment("), "read-back must not call segment(): " + body);
    }

    @Test
    void presentedCapturesUseTheReadBackSeatNotSegment() throws IOException {
        String store = readSource(STORE);
        String axisCapture = slice(store,
                "public synchronized boolean capturePresentedSlab(",
                "public synchronized boolean capturePresentedGeneralSlab(");
        assertTrue(axisCapture.contains("axisSpace.readSegment("), axisCapture);
        assertFalse(axisCapture.contains("axisSpace.segment("), axisCapture);
        assertTrue(axisCapture.contains("if (segment == null)"), axisCapture);
        String generalCapture = slice(store,
                "public synchronized boolean capturePresentedGeneralSlab(",
                "public synchronized LayerRange[] layerRanges(");
        assertTrue(generalCapture.contains("generalSpace.readSegment("), generalCapture);
        assertFalse(generalCapture.contains("generalSpace.segment("), generalCapture);
        assertTrue(generalCapture.contains("if (segment == null)"), generalCapture);
    }
}
