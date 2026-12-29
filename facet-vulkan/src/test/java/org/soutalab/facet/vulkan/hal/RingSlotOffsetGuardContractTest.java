package org.soutalab.facet.vulkan.hal;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A ring's slot offsets are refused whole when they name no byte of that slot.
 * {@link FrameLinearRing#mappedAddress} translated any offset - negative, or past
 * the slot's capacity - into a raw address outside the slot's mapping for a caller
 * to write through, and {@link RecordsRing#mappedAddress} did the same across its
 * shared mapping, where an offset from another slot lands in a neighbouring
 * frame's records (and one past the carved regions lands in the uncarved tail).
 * The trim routes subtracted the region base without checking either, so an end
 * from another slot could line up with this slot's cursor and rewind it under a
 * live slice.
 * <p>
 * Both rings build real Vulkan buffers, so the guard arithmetic is executed
 * directly (the static helpers the production methods call) and the wiring - that
 * each production method runs its guard before translating or trimming - is pinned
 * at the source, in the house style for device-bound seats. The bounds are
 * literals here, not read back from the classes under test: a slot of 1024 bytes,
 * regions of 1024 bytes.
 */
class RingSlotOffsetGuardContractTest {

    private static String read(String repoRelative) throws IOException {
        Path direct = Paths.get(repoRelative);
        Path fromModule = Paths.get("..").resolve(repoRelative);
        Path file = Files.exists(direct) ? direct : fromModule;
        return Files.readString(file).replace("\r\n", "\n");
    }

    @Test
    void frameRingOffsetsInsideTheSlotStayValid() {
        FrameLinearRing.requireSlotOffset(0, 0L, 1024L, "mappedAddress");
        FrameLinearRing.requireSlotOffset(0, 1L, 1024L, "mappedAddress");
        FrameLinearRing.requireSlotOffset(1, 1023L, 1024L, "mappedAddress");
        // One past the end is an empty slice's address, as the staging adapter
        // already treats it; it must stay valid.
        FrameLinearRing.requireSlotOffset(1, 1024L, 1024L, "mappedAddress");
    }

    @Test
    void frameRingOffsetsOutsideTheSlotAreRefused() {
        assertThrows(IllegalArgumentException.class,
                () -> FrameLinearRing.requireSlotOffset(0, -1L, 1024L, "mappedAddress"));
        assertThrows(IllegalArgumentException.class,
                () -> FrameLinearRing.requireSlotOffset(0, 1025L, 1024L, "mappedAddress"));
        assertThrows(IllegalArgumentException.class,
                () -> FrameLinearRing.requireSlotOffset(0, Long.MIN_VALUE, 1024L, "mappedAddress"));
        assertThrows(IllegalArgumentException.class,
                () -> FrameLinearRing.requireSlotOffset(0, Long.MAX_VALUE, 1024L, "mappedAddress"));
        // The records window is the same guard at the window's bound: an end past
        // the window names a general tenant's slice, not a records slice.
        assertThrows(IllegalArgumentException.class,
                () -> FrameLinearRing.requireSlotOffset(0, 513L, 512L, "trimRecordsTail end"));
        FrameLinearRing.requireSlotOffset(0, 512L, 512L, "trimRecordsTail end");
    }

    @Test
    void recordsRingOffsetsInsideTheRegionStayValid() {
        RecordsRing.requireRegionOffset(0, 0L, 1024L, "mappedAddress");
        RecordsRing.requireRegionOffset(0, 1024L, 1024L, "mappedAddress");
        RecordsRing.requireRegionOffset(1, 1024L, 1024L, "mappedAddress");
        RecordsRing.requireRegionOffset(1, 2047L, 1024L, "mappedAddress");
        RecordsRing.requireRegionOffset(1, 2048L, 1024L, "mappedAddress");
        RecordsRing.requireRegionOffset(2, 3072L, 1024L, "trimTail end");
    }

    @Test
    void recordsRingOffsetsFromAnotherSlotAreRefused() {
        // Slot 0's last byte is not slot 1's, and slot 2's base is past slot 1's
        // one-past-the-end: both translated into a neighbouring frame's records
        // before the guard.
        assertThrows(IllegalArgumentException.class,
                () -> RecordsRing.requireRegionOffset(1, 1023L, 1024L, "mappedAddress"));
        assertThrows(IllegalArgumentException.class,
                () -> RecordsRing.requireRegionOffset(1, 2049L, 1024L, "mappedAddress"));
        assertThrows(IllegalArgumentException.class,
                () -> RecordsRing.requireRegionOffset(0, -1L, 1024L, "mappedAddress"));
        assertThrows(IllegalArgumentException.class,
                () -> RecordsRing.requireRegionOffset(0, 1025L, 1024L, "trimTail end"));
        assertThrows(IllegalArgumentException.class,
                () -> RecordsRing.requireRegionOffset(1, Long.MIN_VALUE, 1024L, "mappedAddress"));
        assertThrows(IllegalArgumentException.class,
                () -> RecordsRing.requireRegionOffset(1, Long.MAX_VALUE, 1024L, "mappedAddress"));
    }

    @Test
    void theProductionMethodsRunTheGuardBeforeTranslatingOrTrimming() throws IOException {
        String frame = read(
                "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/hal/FrameLinearRing.java");
        int frameGuard = frame.indexOf(
                "requireSlotOffset(slot, offset, this.allocators[slot].capacity(), \"mappedAddress\")");
        int frameTranslate = frame.indexOf("return this.mapped[slot] + offset;");
        assertTrue(frameGuard >= 0 && frameTranslate > frameGuard,
                "FrameLinearRing.mappedAddress must guard the offset before translating it");
        assertTrue(frame.contains(
                        "requireSlotOffset(slot, end, this.recordsWindowBytes, \"trimRecordsTail end\")")
                        && frame.contains(
                        "requireSlotOffset(slot, newEnd, this.recordsWindowBytes, \"trimRecordsTail newEnd\")"),
                "FrameLinearRing.trimRecordsTail must guard both ends at the window bound");

        String records = read(
                "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/hal/RecordsRing.java");
        int recordsGuard = records.indexOf(
                "requireRegionOffset(slot, offset, this.regionBytes, \"mappedAddress\")");
        int recordsTranslate = records.indexOf("return this.mapped + offset;");
        assertTrue(recordsGuard >= 0 && recordsTranslate > recordsGuard,
                "RecordsRing.mappedAddress must guard the offset before translating it");
        assertTrue(records.contains(
                        "requireRegionOffset(slot, end, this.regionBytes, \"trimTail end\")")
                        && records.contains(
                        "requireRegionOffset(slot, newEnd, this.regionBytes, \"trimTail newEnd\")"),
                "RecordsRing.trimTail must guard both ends at the region bound");
    }
}
